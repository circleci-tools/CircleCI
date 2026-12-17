package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.google.gson.Gson
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object PipelineTriggerParametersHttpSpec : Spek({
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
