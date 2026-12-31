package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Actor
import com.github.unhappychoice.circleci.v2.response.Schedule
import com.github.unhappychoice.circleci.v2.response.ScheduleAdapterFactory
import com.github.unhappychoice.circleci.v2.response.ScheduleListResponse
import com.github.unhappychoice.circleci.v2.response.ScheduleTimetable
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonNull
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import java.net.InetSocketAddress

object ScheduleResponseSpec : Spek({
    test("decodes a schedule from the get-by-ID response") {
        val json = scheduleJson(""""days-of-week": ["TUE"]""", "null", """"https://example.com/avatar.png"""")
        withScheduleResponse("/api/v2/schedule/$scheduleId", json) { client ->
            val schedule = client.getScheduleById(scheduleId).blockingFirst()
            assertScheduleFields(projectSlug, schedule)
            assertNull(schedule.description)
            assertEquals("https://example.com/avatar.png", schedule.actor.avatarUrl)
            assertEquals(ScheduleTimetable(2, listOf(8, 16), listOf("TUE"), null, null), schedule.timetable)
        }
    }

    test("decodes schedules and the next page token from the project response") {
        val item = scheduleJson(""""days-of-month": [12], "months": ["MAR"]""", """"Build the main branch"""")
        val json = """{"items": [$item], "next_page_token": "next-page"}"""
        withScheduleResponse("/api/v2/project/$projectSlug/schedule", json) { client ->
            val response = client.getProjectSchedules(projectSlug).blockingFirst()
            assertFalse(response.toString().contains("dummy-secret"))
            val schedule = response.items.single()
            assertScheduleFields(projectSlug, schedule)
            assertEquals("Build the main branch", schedule.description)
            assertNull(schedule.actor.avatarUrl)
            assertEquals(ScheduleTimetable(2, listOf(8, 16), null, listOf(12), listOf("MAR")), schedule.timetable)
            assertEquals("next-page", response.nextPageToken)
        }
    }

    test("preserves schedule field names when serializing a page") {
        val item = scheduleJson(descriptionJson = "\"Nightly\"", avatarUrlJson = "\"https://example.com/avatar.png\"")
        val page = JsonParser.parseString("""{"items":[$item]}""")
        val gson = Gson()
        assertEquals(page, gson.toJsonTree(gson.fromJson(page, ScheduleListResponse::class.java)))
    }

    test("delegates standalone actor decoding without requiring schedule fields") {
        val adapter = ScheduleAdapterFactory().create(Gson(), TypeToken.get(Actor::class.java))
        val json = """{"id":"actor-id","login":"example","name":"Example"}"""

        assertEquals(Actor("actor-id", "example", "Example", null), adapter.fromJson(json))
    }

    test("decodes a timetable without optional calendar fields or JDK Unsafe") {
        val gson = GsonBuilder().disableJdkUnsafe().create()
        val json = """{"per-hour":2,"hours-of-day":[8,16]}"""

        assertEquals(ScheduleTimetable(2, listOf(8, 16), null, null, null), gson.fromJson(json, ScheduleTimetable::class.java))
    }

    test("rejects a null schedule") {
        assertInvalidSchedule("null")
    }

    val requiredFields = listOf(
        "id", "created-at", "updated-at", "project-slug", "name", "parameters", "actor", "timetable",
        "actor.id", "actor.login", "actor.name", "timetable.per-hour", "timetable.hours-of-day"
    )
    requiredFields.forEach { path ->
        listOf("missing", "null").forEach { state ->
            test("rejects a schedule with a $state $path") {
                val json = JsonParser.parseString(scheduleJson()).asJsonObject
                val parent = if ('.' in path) json.getAsJsonObject(path.substringBefore('.')) else json
                val field = path.substringAfter('.')
                if (state == "missing") parent.remove(field) else parent.add(field, JsonNull.INSTANCE)
                assertInvalidSchedule(json.toString())
            }
        }
    }

    listOf("hours-of-day", "days-of-week", "days-of-month", "months").forEach { field ->
        test("rejects null entries in $field") {
            val json = JsonParser.parseString(scheduleJson()).asJsonObject
            json.getAsJsonObject("timetable").add(field, JsonParser.parseString("[null]"))
            assertInvalidSchedule(json.toString())
        }
    }

    listOf("null", "{}", """{"items":null}""", """{"items":[null]}""", """{"items":[{}]}""").forEach { page ->
        test("rejects an invalid schedule page $page") {
            withScheduleResponse("/api/v2/project/$projectSlug/schedule", page) { client ->
                client.getProjectSchedules(projectSlug).test()
                    .assertNoValues().assertNotComplete().assertError(JsonParseException::class.java)
            }
        }
    }

    test("rejects a schedule whose parameters cannot be decoded as a map") {
        val json = scheduleJson(""""days-of-week": ["TUE"]""", "null", parametersJson = "\"invalid\"")
        withScheduleResponse("/api/v2/schedule/$scheduleId", json) { client ->
            client.getScheduleById(scheduleId).test()
                .assertNoValues().assertNotComplete().assertError(JsonSyntaxException::class.java)
        }
    }

    test("rejects duplicate nested schedule parameters without exposing the key") {
        val parameters = """{"deploy":{"dummy-secret":1,"dummy-secret":2}}"""
        val json = scheduleJson(""""days-of-week": ["TUE"]""", "null", parametersJson = parameters)
        withScheduleResponse("/api/v2/schedule/$scheduleId", json) { client ->
            client.getScheduleById(scheduleId).test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is JsonSyntaxException && error.message == "duplicate key"
                }
        }
    }
})

private const val projectSlug = "gh/example/project"
private const val scheduleId = "497f6eca-6276-4993-bfeb-53cbbbba6f08"

internal fun scheduleJson(
    calendarFields: String = """"days-of-week": ["TUE"]""",
    descriptionJson: String = "null",
    avatarUrlJson: String = "null",
    parametersJson: String = """{"deploy_token": "dummy-secret"}"""
) = """
    {
      "id": "$scheduleId",
      "created-at": "2019-08-24T14:15:22Z",
      "updated-at": "2019-08-25T14:15:22Z",
      "project-slug": "$projectSlug",
      "name": "Scheduled build",
      "description": $descriptionJson,
      "parameters": $parametersJson,
      "actor": {"id": "$scheduleId", "login": "example", "name": "Example", "avatar_url": $avatarUrlJson},
      "timetable": {
        "per-hour": 2,
        "hours-of-day": [8, 16],
        $calendarFields
      }
    }
""".trimIndent()

private fun assertInvalidSchedule(json: String) {
    withScheduleResponse("/api/v2/schedule/$scheduleId", json) { client ->
        client.getScheduleById(scheduleId).test()
            .assertNoValues().assertNotComplete().assertError(JsonParseException::class.java)
    }
}

private fun assertScheduleFields(projectSlug: String, schedule: Schedule) {
    assertEquals("2019-08-24T14:15:22Z", schedule.createdAt)
    assertEquals("2019-08-25T14:15:22Z", schedule.updatedAt)
    assertEquals(projectSlug, schedule.projectSlug)
    assertEquals(mapOf("deploy_token" to "dummy-secret"), schedule.parameters)
    assertFalse(schedule.toString().contains("dummy-secret"))
}

private fun withScheduleResponse(path: String, json: String, test: (CircleCIAPIClientV2) -> Unit) {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(path) { exchange ->
        val body = json.toByteArray()
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    try {
        server.start()
        test(CircleCIAPIClient("test-token").clientV2("http://127.0.0.1:${server.address.port}/api/v2/"))
    } finally {
        server.stop(0)
    }
}
