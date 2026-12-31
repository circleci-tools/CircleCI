package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.CreateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.ScheduleAttributionActor
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleTimetable
import com.github.unhappychoice.circleci.v2.response.Schedule
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ScheduleRequestSpec : Spek({
    val parametersJson = """{"branch":"main","deploy_token":"dummy-secret","replicas":2,"marker":9007199254740993}"""
    lateinit var request: Request
    val httpClient = OkHttpClient.Builder().addInterceptor { chain ->
        request = chain.request()
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (request.method == "POST") 201 else 200)
            .message("OK")
            .body(scheduleJson(parametersJson = parametersJson).toResponseBody())
            .build()
    }.build()
    val client = CircleCIAPIClient("test-token", "https://circleci.com/api/", httpClient).clientV2()

    test("retains the original schedule update JVM constructors and copy methods") {
        val type = UpdateScheduleParameters::class.java
        val parameterTypes = arrayOf(
            String::class.java, String::class.java, Map::class.java,
            UpdateScheduleTimetable::class.java, ScheduleAttributionActor::class.java
        )
        val int = Int::class.javaPrimitiveType
        val marker = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        val timetable = UpdateScheduleTimetable(hoursOfDay = listOf(8))
        val parameters = mapOf("branch" to "main", "deploy" to true)
        val actor = ScheduleAttributionActor.SYSTEM
        val arguments = arrayOf("Nightly", null, parameters, timetable, actor)
        val expected = UpdateScheduleParameters("Nightly", null, parameters, timetable, actor)
        val clearing = expected.copy(clearDescription = true)

        assertEquals(expected, type.getConstructor(*parameterTypes).newInstance(*arguments))
        val defaultConstructor = type.getConstructor(*parameterTypes, int, marker)
        assertEquals(UpdateScheduleParameters(name = "Nightly"), defaultConstructor.newInstance(
            "Nightly", null, null, null, null, 0b11110, null
        ))
        assertEquals(expected.copy(name = null, description = "Nightly build"), defaultConstructor.newInstance(
            "Ignored", "Nightly build", parameters, timetable, actor, 0b00001, null
        ))
        assertEquals(UpdateScheduleParameters(), type.getConstructor().newInstance())

        assertEquals(clearing, type.getMethod("copy", *parameterTypes).invoke(clearing, *arguments))
        val defaultCopy = type.getMethod("copy\$default", type, *parameterTypes, int, Any::class.java)
        assertEquals(clearing.copy(name = "Weekly"), defaultCopy.invoke(
            null, clearing, "Weekly", null, null, null, null, 0b11110, null
        ))
        assertEquals(clearing.copy(description = "Nightly build"), defaultCopy.invoke(
            null, clearing, "Ignored", "Nightly build", parameters, timetable, actor, 0b00001, null
        ))
    }

    test("Gson round-trips omitted, null, and string schedule descriptions") {
        val gson = Gson()
        mapOf(
            "{}" to UpdateScheduleParameters(),
            """{"description":null}""" to UpdateScheduleParameters(clearDescription = true),
            """{"description":"Nightly build"}""" to UpdateScheduleParameters(description = "Nightly build")
        ).forEach { (json, expected) ->
            val decoded = gson.fromJson(json, UpdateScheduleParameters::class.java)
            assertEquals(expected, decoded)
            assertEquals(json, gson.toJson(decoded))
        }
    }

    test("updateSchedule sends a decoded null description alone and with other fields") {
        listOf(
            """{"description":null}""",
            """{"description":null,"name":"Nightly","timetable":{"hours-of-day":[8]}}"""
        ).forEach { json ->
            val parameters = Gson().fromJson(json, UpdateScheduleParameters::class.java)
            client.updateSchedule("schedule-id", parameters).blockingFirst()

            assertEquals("PATCH", request.method)
            assertRequestBody(request, json)
        }
    }

    test("Gson reads schedule update fields and ignores the local clear flag") {
        val json = """
            {"description":"Nightly build","timetable":{"hours-of-day":[8]},"attribution-actor":"system","clearDescription":true}
        """.trimIndent()
        val expected = UpdateScheduleParameters(
            description = "Nightly build",
            timetable = UpdateScheduleTimetable(hoursOfDay = listOf(8)),
            attributionActor = ScheduleAttributionActor.SYSTEM
        )

        assertEquals(expected, Gson().fromJson(json, UpdateScheduleParameters::class.java))
    }

    test("Gson rejects duplicate schedule parameters without exposing the key") {
        val gson = Gson()
        listOf(
            """{"parameters":{"branch":"main","secret":1,"secret":null}}""",
            """{"description":null,"parameters":{"branch":"main","deploy":{"secret":1,"secret":2}}}""",
            """{"description":"Nightly","parameters":{"branch":"main","deploy":[{"secret":1,"secret":2}]}}"""
        ).forEach { json ->
            val error = assertThrows(JsonSyntaxException::class.java) {
                gson.fromJson(json, UpdateScheduleParameters::class.java)
            }
            assertEquals("duplicate key", error.message)
        }
    }

    test("Gson allows replacing an initial null schedule parameter with a large integer") {
        val gson = Gson()
        val json = """{"description":"Nightly","parameters":{"branch":"main","id":null,"id":9007199254740993}}"""
        val decoded = gson.fromJson(json, UpdateScheduleParameters::class.java)

        assertEquals(
            """{"description":"Nightly","parameters":{"branch":"main","id":9007199254740993}}""",
            gson.toJson(decoded)
        )
    }

    test("updateSchedule preserves decoded numbers with omitted and null descriptions") {
        listOf(
            """{"parameters":$parametersJson}""",
            """{"parameters":$parametersJson,"description":null}"""
        ).forEach { json ->
            val parameters = Gson().fromJson(json, UpdateScheduleParameters::class.java)
            client.updateSchedule("schedule-id", parameters).blockingFirst()

            assertEquals("PATCH", request.method)
            assertEquals(json, requestBody(request))
        }
    }

    test("fractional schedule response parameters retain precision but cannot be sent in an update") {
        val json = scheduleJson(parametersJson = """{"branch":"main","threshold":0.1234567890123456789}""")
        val schedule = Gson().fromJson(json, Schedule::class.java)

        assertEquals("0.1234567890123456789", schedule.parameters.getValue("threshold").toString())
        assertThrows(IllegalArgumentException::class.java) {
            UpdateScheduleParameters(parameters = schedule.parameters)
        }
    }

    test("updateSchedule preserves numeric parameters returned by getScheduleById") {
        val schedule = client.getScheduleById("schedule-id").blockingFirst()
        val parameters = UpdateScheduleParameters(parameters = schedule.parameters)
        assertFalse(parameters.toString().contains("dummy-secret"))
        client.updateSchedule(schedule.id, parameters).blockingFirst()

        assertEquals("PATCH", request.method)
        assertEquals("""{"parameters":$parametersJson}""", requestBody(request))
    }

    test("createSchedule sends the weekly timetable, attribution actor, and pipeline parameters") {
        val parameters = CreateScheduleParameters(
            name = "Nightly",
            timetable = CreateScheduleTimetable(1, listOf(2), daysOfWeek = listOf("MON", "FRI")),
            attributionActor = ScheduleAttributionActor.SYSTEM,
            parameters = mapOf("tag" to "v1.0", "deploy_token" to "dummy-secret", "deploy_prod" to true)
        )
        assertFalse(parameters.toString().contains("dummy-secret"))
        client.createSchedule("gh/example/project", parameters).blockingFirst()

        assertEquals("POST", request.method)
        assertRequestBody(
            request,
            """
            {
                "name": "Nightly",
                "timetable": {"per-hour": 1, "hours-of-day": [2], "days-of-week": ["MON", "FRI"]},
                "attribution-actor": "system",
                "parameters": {"tag": "v1.0", "deploy_token": "dummy-secret", "deploy_prod": true}
            }
            """
        )
    }

    test("createSchedule sends the monthly timetable") {
        val parameters = CreateScheduleParameters(
            name = "Monthly",
            timetable = CreateScheduleTimetable(1, listOf(9), daysOfMonth = listOf(1, 15)),
            attributionActor = ScheduleAttributionActor.SYSTEM,
            parameters = mapOf("branch" to "main")
        )
        client.createSchedule("gh/example/project", parameters).blockingFirst()

        assertEquals("POST", request.method)
        assertRequestBody(
            request,
            """
            {
                "name": "Monthly",
                "timetable": {"per-hour": 1, "hours-of-day": [9], "days-of-month": [1, 15]},
                "attribution-actor": "system",
                "parameters": {"branch": "main"}
            }
            """
        )
    }

    test("rejects schedule creation without a branch or tag at construction") {
        val timetable = CreateScheduleTimetable(1, listOf(9), daysOfWeek = listOf("MON"))
        listOf(emptyMap(), mapOf("deploy" to true)).forEach { parameters ->
            assertThrows(IllegalArgumentException::class.java) {
                CreateScheduleParameters("Nightly", timetable, ScheduleAttributionActor.SYSTEM, parameters)
            }
        }
    }

    test("rejects supplied schedule update parameters without a branch or tag at construction") {
        listOf(emptyMap(), mapOf("deploy" to true)).forEach { parameters ->
            assertThrows(IllegalArgumentException::class.java) {
                UpdateScheduleParameters(parameters = parameters)
            }
        }
    }

    test("updateSchedule sends a tag without a branch") {
        val parameters = UpdateScheduleParameters(parameters = mapOf("tag" to "v1.0"))
        client.updateSchedule("schedule-id", parameters).blockingFirst()

        assertRequestBody(request, """{"parameters":{"tag":"v1.0"}}""")
    }

    test("rejects a create timetable without a day selector at construction") {
        assertThrows(IllegalArgumentException::class.java) {
            CreateScheduleTimetable(1, listOf(9))
        }
    }

    test("rejects a create timetable with both day selectors at construction") {
        assertThrows(IllegalArgumentException::class.java) {
            CreateScheduleTimetable(1, listOf(9), daysOfWeek = listOf("MON"), daysOfMonth = listOf(1))
        }
    }

    test("rejects an update timetable with both day selectors at construction") {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateScheduleTimetable(daysOfWeek = listOf("MON"), daysOfMonth = listOf(1))
        }
    }

    test("updateSchedule sends only the days of the week when patching a weekly timetable") {
        val parameters = UpdateScheduleParameters(timetable = UpdateScheduleTimetable(daysOfWeek = listOf("MON")))
        client.updateSchedule("schedule-id", parameters).blockingFirst()

        assertEquals("PATCH", request.method)
        assertRequestBody(request, """{"timetable":{"days-of-week":["MON"]}}""")
    }

    test("updateSchedule sends only the days of the month when patching a monthly timetable") {
        val parameters = UpdateScheduleParameters(timetable = UpdateScheduleTimetable(daysOfMonth = listOf(1, 15)))
        client.updateSchedule("schedule-id", parameters).blockingFirst()

        assertEquals("PATCH", request.method)
        assertRequestBody(request, """{"timetable":{"days-of-month":[1,15]}}""")
    }

    test("updateSchedule sends only the new hours when patching the timetable") {
        val parameters = UpdateScheduleParameters(timetable = UpdateScheduleTimetable(hoursOfDay = listOf(5, 17)))
        client.updateSchedule("schedule-id", parameters).blockingFirst()

        assertEquals("PATCH", request.method)
        assertRequestBody(request, """{"timetable":{"hours-of-day":[5,17]}}""")
    }
})

private fun assertRequestBody(request: Request, expectedJson: String) {
    assertEquals(JsonParser.parseString(expectedJson), JsonParser.parseString(requestBody(request)))
}

private fun requestBody(request: Request): String {
    val buffer = Buffer()
    requireNotNull(request.body).writeTo(buffer)
    return buffer.readUtf8()
}
