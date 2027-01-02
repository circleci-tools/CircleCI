package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
import com.google.gson.JsonParseException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object PipelineNumberHttpSpec : Spek({
    val slug = "gh/example/project"
    val request = TriggerPipelineRunRequest(definitionId = "definition-id")

    fun response(number: String) =
        """{"id":"pipeline-id","number":$number,"state":"pending","created_at":"2026-01-01T00:00:00Z"}"""

    listOf("9223372036854775808", "-9223372036854775809", "9007199254740992.5", "\"42\"").forEach { number ->
        test("pipeline lookups and listings reject $number") {
            withPipelineServer { server, client ->
                val item = response(number)
                server.enqueue(MockResponse(body = item))
                server.enqueue(MockResponse(body = """{"items":[$item]}"""))

                client.getPipelineById("pipeline-id").test().assertFailure(JsonParseException::class.java)
                client.listPipelines().test().assertFailure(JsonParseException::class.java)
            }
        }

        test("both pipeline creation endpoints reject $number") {
            withPipelineServer { server, client ->
                val body = response(number)
                repeat(2) { server.enqueue(MockResponse(code = 201, body = body)) }

                client.triggerNewPipeline(slug).test().assertFailure(JsonParseException::class.java)
                client.triggerPipelineRun("gh", "example", "project", request).test()
                    .assertFailure(JsonParseException::class.java)
            }
        }
    }

    test("triggerPipelineRun preserves an explicit null number") {
        withPipelineServer { server, client ->
            server.enqueue(MockResponse(code = 201, body = """{"id":"pipeline-id","number":null}"""))

            client.triggerPipelineRun("gh", "example", "project", request).test()
                .assertResult(PipelineRunResult.Created("pipeline-id"))
        }
    }

    test("a created pipeline can be looked up by Long.MAX_VALUE without losing precision") {
        withPipelineServer { server, client ->
            val body = response("9223372036854775807")
            server.enqueue(MockResponse(code = 201, body = body))
            server.enqueue(MockResponse(body = body))

            val created = client.triggerNewPipeline(slug).blockingSingle()
            assertEquals(Long.MAX_VALUE, created.number)
            val pipeline = client.getPipelineByNumber(slug, created.number).blockingSingle()
            assertEquals(Long.MAX_VALUE, pipeline.number)
            server.takeRequest()
            assertEquals("9223372036854775807", server.takeRequest().url.pathSegments.last())
        }
    }
})

private fun withPipelineServer(block: (MockWebServer, CircleCIAPIClientV2) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        block(server, CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2())
    }
}
