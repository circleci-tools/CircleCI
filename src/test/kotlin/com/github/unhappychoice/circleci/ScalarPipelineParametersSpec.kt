package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import com.github.unhappychoice.circleci.v2.request.CreateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.CreateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.ScheduleAttributionActor
import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleParameters
import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ScalarPipelineParametersSpec : Spek({
    val gson = Gson()
    val timetable = CreateScheduleTimetable(1, listOf(9), daysOfWeek = listOf("MON"))
    val requests = mapOf<String, (Map<String, Any>) -> Any>(
        "triggerNewPipeline" to { TriggerNewPipelineRequest(parameters = it) },
        "continuePipeline" to { ContinuePipelineRequest("key", "version: 2.1", it) },
        "createSchedule" to { CreateScheduleParameters("Nightly", timetable, ScheduleAttributionActor.SYSTEM, it) },
        "updateSchedule" to { UpdateScheduleParameters(parameters = it) }
    )

    requests.forEach { (endpoint, create) ->
        test("$endpoint rejects unsupported parameters at construction") {
            listOf(arrayOf("a"), listOf("a", "b"), mapOf("nested" to true), 1.5, 0.25f).forEach { value ->
                assertThrows(IllegalArgumentException::class.java) {
                    create(mapOf("branch" to "main", "value" to value))
                }
            }
        }

        test("$endpoint rejects fractional parameters when Gson bypasses the constructor") {
            val type = create(mapOf("branch" to "main")).javaClass
            val json = """{"parameters":{"branch":"main","value":1.00000000000000001}}"""
            assertThrows(IllegalArgumentException::class.java) { gson.fromJson(json, type) }
        }

        test("$endpoint checks parameters again when encoding a mutable map") {
            val parameters = mutableMapOf<String, Any>("branch" to "main")
            val request = create(parameters)
            parameters["targets"] = listOf("a", "b")
            assertThrows(IllegalArgumentException::class.java) { gson.toJson(request) }
        }

        test("$endpoint preserves scalar parameters through a JSON round trip") {
            val request = create(mapOf("branch" to "main", "deploy" to true, "count" to -2, "marker" to 9007199254740993L))
            val json = gson.toJson(request)
            val decoded = gson.fromJson(json, request.javaClass)
            val expected = """{"branch":"main","deploy":true,"count":-2,"marker":9007199254740993}"""
            assertEquals(expected, gson.toJsonTree(decoded).asJsonObject.get("parameters").toString())
        }
    }

    test("continuation and schedule creation expose decoded integers without rounding") {
        val marker = 9007199254740993L
        val parameters = mapOf("branch" to "main", "marker" to marker)
        val continuation = ContinuePipelineRequest("key", "version: 2.1", parameters)
        val schedule = CreateScheduleParameters("Nightly", timetable, ScheduleAttributionActor.SYSTEM, parameters)

        val decodedContinuation = gson.fromJson(gson.toJson(continuation), continuation.javaClass)
        val decodedSchedule = gson.fromJson(gson.toJson(schedule), schedule.javaClass)
        assertEquals(marker, (requireNotNull(decodedContinuation.parameters).getValue("marker") as Number).toLong())
        assertEquals(marker, (decodedSchedule.parameters.getValue("marker") as Number).toLong())
    }

    test("triggerPipelineRun still accepts structured parameters") {
        val request = TriggerPipelineRunRequest(parameters = mapOf("targets" to listOf("a", "b")))
        assertEquals("""{"parameters":{"targets":["a","b"]}}""", gson.toJson(request))
    }
})
