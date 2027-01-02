package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
import com.google.gson.JsonParseException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object PipelineNumberHttpSpec : Spek({
    val slug = "gh/example/project"
    val request = TriggerPipelineRunRequest(definitionId = "definition-id")

    listOf("9223372036854775808", "-9223372036854775809", "9007199254740992.5").forEach { number ->
        test("pipeline lookups, listings and creation reject number $number") {
            MockWebServer().use { server ->
                server.start()
                val body = """{"id":"pipeline-id","number":$number}"""
                server.enqueue(MockResponse(body = body))
                server.enqueue(MockResponse(body = """{"items":[$body]}"""))
                server.enqueue(MockResponse(code = 201, body = body))
                server.enqueue(MockResponse(code = 201, body = body))
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                client.getPipelineById("pipeline-id").test().assertNoValues().assertError(JsonParseException::class.java)
                client.listPipelines().test().assertNoValues().assertError(JsonParseException::class.java)
                client.triggerNewPipeline(slug).test().assertNoValues().assertError(JsonParseException::class.java)
                client.triggerPipelineRun("gh", "example", "project", request).test()
                    .assertNoValues().assertError(JsonParseException::class.java)
            }
        }
    }

    test("only triggerPipelineRun accepts an explicit null pipeline number") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"id":"pipeline-id","number":null}"""
            server.enqueue(MockResponse(body = body))
            server.enqueue(MockResponse(code = 201, body = body))
            server.enqueue(MockResponse(code = 201, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getPipelineById("pipeline-id").test().assertNoValues().assertError(JsonParseException::class.java)
            client.triggerNewPipeline(slug).test().assertNoValues().assertError(JsonParseException::class.java)
            client.triggerPipelineRun("gh", "example", "project", request).test()
                .assertResult(PipelineRunResult.Created("pipeline-id"))
        }
    }

    test("creation and listing preserve Long.MAX_VALUE for lookup by number") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"id":"pipeline-id","number":9223372036854775807}"""
            server.enqueue(MockResponse(code = 201, body = body))
            server.enqueue(MockResponse(body = body))
            server.enqueue(MockResponse(body = """{"items":[$body]}"""))
            server.enqueue(MockResponse(code = 201, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val created = client.triggerNewPipeline(slug).blockingSingle()
            assertEquals(Long.MAX_VALUE, created.number)
            server.takeRequest(1, SECONDS)
            val pipeline = client.getPipelineByNumber(slug, created.number).blockingSingle()
            assertEquals(Long.MAX_VALUE, pipeline.number)
            assertEquals(Long.MAX_VALUE.toString(), server.takeRequest(1, SECONDS)?.url?.pathSegments?.last())
            assertEquals(Long.MAX_VALUE, client.listPipelines().blockingSingle().items.single().number)
            client.triggerPipelineRun("gh", "example", "project", request).test()
                .assertResult(PipelineRunResult.Created("pipeline-id", Long.MAX_VALUE))
        }
    }
})
