package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import com.github.unhappychoice.circleci.v2.request.CreateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.CreateTriggerRequest
import com.github.unhappychoice.circleci.v2.request.RollbackProjectRequest
import com.google.gson.Gson
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object V2RequestParametersHttpSpec : Spek({
    val integers = """"replicas":2,"marker":9007199254740993"""

    test("createSchedule preserves integer parameters after decoding") {
        val timetable = """{"per-hour":1,"hours-of-day":[2],"days-of-week":["MON"]}"""
        val json = """{"name":"Nightly","timetable":$timetable,"attribution-actor":"system","parameters":{"branch":"main",$integers}}"""
        val request = Gson().fromJson(json, CreateScheduleParameters::class.java)
        assertIntegerParameters(request.parameters)
        assertEquals(json, requestBody("""{"id":"schedule-id"}""") {
            it.createSchedule("gh/example/project", request).blockingSingle()
        })
    }

    val cases = mapOf(
        "integer parameters" to ""","parameters":{$integers}""",
        "omitted parameters" to ""
    )

    cases.forEach { (description, parameters) ->
        fun assertParameters(actual: Map<String, Any>?) {
            if (parameters.isEmpty()) assertNull(actual) else assertIntegerParameters(requireNotNull(actual))
        }

        test("createTrigger preserves $description after decoding") {
            val source = """{"provider":"schedule","schedule":{"cron_expression":"0 2 * * *"}}"""
            val json = """{"event_source":$source,"checkout_ref":"main","config_ref":"main","event_name":"nightly"$parameters}"""
            val request = Gson().fromJson(json, CreateTriggerRequest::class.java)
            assertParameters(request.parameters)
            assertEquals(json, requestBody("""{"id":"trigger-id"}""") {
                it.createTrigger("project-id", "definition-id", request).blockingSingle()
            })
        }

        test("continuePipeline preserves $description after decoding") {
            val json = """{"continuation-key":"key","configuration":"version: 2.1"$parameters}"""
            val request = Gson().fromJson(json, ContinuePipelineRequest::class.java)
            assertParameters(request.parameters)
            assertEquals(json, requestBody("""{"message":"Pipeline continued"}""") {
                it.continuePipeline(request).blockingSingle()
            })
        }

        test("rollbackProject preserves $description after decoding") {
            val json = """{"environment_name":"prod","component_name":"web","current_version":"2","target_version":"1"$parameters}"""
            val request = Gson().fromJson(json, RollbackProjectRequest::class.java)
            assertParameters(request.parameters)
            assertEquals(json, requestBody("""{"id":"rollback-id","rollback_type":"PIPELINE"}""") {
                it.rollbackProject("project-id", request).blockingSingle()
            })
        }
    }
})

private fun assertIntegerParameters(parameters: Map<String, Any>) {
    assertEquals("2", (parameters.getValue("replicas") as Number).toString())
    assertEquals("9007199254740993", (parameters.getValue("marker") as Number).toString())
}

private fun requestBody(response: String, send: (CircleCIAPIClientV2) -> Unit): String =
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = response))
        send(CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2())
        requireNotNull(server.takeRequest().body).utf8()
    }
