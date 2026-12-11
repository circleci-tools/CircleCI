package com.github.unhappychoice.circleci

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

object PipelineDefinitionDeletionHttpSpec : Spek({
    test("deletePipelineDefinition sends DELETE for the project and definition IDs and decodes the confirmation") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val message = "Pipeline definition deleted."
            server.enqueue(MockResponse(body = """{"message":"$message"}"""))

            assertEquals(message, client.deletePipelineDefinition("project-id", "definition-id").blockingSingle().message)
            val request = requireNotNull(server.takeRequest(1, SECONDS))
            assertEquals("DELETE", request.method)
            assertEquals("/api/v2/projects/project-id/pipeline-definitions/definition-id", request.target)
        }
    }

    test("deletePipelineDefinition propagates the HTTP status and body for a missing pipeline definition") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val body = """{"message":"Pipeline definition not found."}"""
            server.enqueue(MockResponse(code = 404, body = body))

            client.deletePipelineDefinition("project-id", "missing-definition").test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})
