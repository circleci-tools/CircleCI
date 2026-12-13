package com.github.unhappychoice.circleci

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

object TriggerDeletionHttpSpec : Spek({
    test("deleteTrigger sends DELETE for the project and trigger IDs and decodes the confirmation") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val message = "Trigger deleted."
            server.enqueue(MockResponse(body = """{"message":"$message"}"""))

            assertEquals(message, client.deleteTrigger("project-id", "trigger-id").blockingSingle().message)
            val request = requireNotNull(server.takeRequest(1, SECONDS))
            assertEquals("DELETE", request.method)
            assertEquals("/api/v2/projects/project-id/triggers/trigger-id", request.target)
        }
    }

    test("deleteTrigger propagates the HTTP status and body for a missing trigger") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val body = """{"message":"Trigger not found."}"""
            server.enqueue(MockResponse(code = 404, body = body))

            client.deleteTrigger("project-id", "missing-trigger").test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})
