package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.google.gson.Gson
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object PipelineTriggerParametersHttpSpec : Spek({
    listOf("branch" to "main", "tag" to "v1").forEach { (field, value) ->
        val ref = """{"$field":"$value"}"""
        test("triggerNewPipeline preserves a decoded $field") {
            val request = Gson().fromJson(ref, TriggerNewPipelineRequest::class.java)
            assertEquals(ref, triggerBody { it.triggerNewPipeline("gh/example/project", request).blockingSingle() })
        }

        test("triggerPipelineRun preserves matching decoded $field references") {
            val json = """{"definition_id":"id","config":$ref,"checkout":$ref,"parameters":{"marker":9007199254740993}}"""
            val request = Gson().fromJson(json, TriggerPipelineRunRequest::class.java)
            assertEquals(json, triggerBody { it.triggerPipelineRun("gh", "example", "project", request).blockingSingle() })
        }
    }

    test("triggerNewPipeline rejects conflicting selectors during decoding") {
        assertThrows(IllegalArgumentException::class.java) {
            Gson().fromJson("""{"branch":"main","tag":"v1"}""", TriggerNewPipelineRequest::class.java)
        }
    }

    listOf(
        """{"config":{}}""",
        """{"checkout":{"branch":"main","tag":"v1"}}""",
        """{"config":{"branch":"main"},"checkout":{"tag":"v1"}}"""
    ).forEach { json ->
        test("triggerPipelineRun rejects invalid references during decoding of $json") {
            assertThrows(IllegalArgumentException::class.java) {
                Gson().fromJson(json, TriggerPipelineRunRequest::class.java)
            }
        }
    }

    val cases = mapOf(
        "integer parameters" to """{"parameters":{"replicas":2,"marker":9007199254740993}}""",
        "omitted parameters" to "{}"
    )

    cases.forEach { (description, json) ->
        test("triggerNewPipeline preserves $description after decoding") {
            val request = Gson().fromJson(json, TriggerNewPipelineRequest::class.java)
            assertEquals(json, triggerBody { it.triggerNewPipeline("gh/example/project", request).blockingSingle() })
        }

        test("triggerPipelineRun preserves $description after decoding") {
            val request = Gson().fromJson(json, TriggerPipelineRunRequest::class.java)
            assertEquals(json, triggerBody { it.triggerPipelineRun("gh", "example", "project", request).blockingSingle() })
        }
    }
})

private fun triggerBody(trigger: (CircleCIAPIClientV2) -> Unit): String =
    MockWebServer().use { server ->
        server.start()
        val response = """{"number":42,"state":"pending","id":"pipeline-id","created_at":"2026-01-01T00:00:00Z"}"""
        server.enqueue(MockResponse(code = 201, body = response))
        trigger(CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2())
        requireNotNull(server.takeRequest().body).utf8()
    }
