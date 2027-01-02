package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.EnvironmentVariableListResponse
import com.google.gson.JsonParseException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit.SECONDS

object ContextEnvironmentVariablesHttpSpec : Spek({
    val contextId = "context-id"
    val path = "/api/v2/context/$contextId/environment-variable"
    val createdAt = "2025-01-02T03:04:05.042Z"

    test("lists context environment variables and follows the encoded page token") {
        val token = "page + token"
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = variablePage("FIRST", createdAt, "\"$token\"")))
            server.enqueue(MockResponse(body = variablePage("SECOND", createdAt, "null")))
            val client = server.contextClient()

            val firstPage = client.listEnvironmentVariablesFromContext(contextId).blockingSingle()
            val firstRequest = server.takeRequest(1, SECONDS)
            assertEquals("GET", firstRequest?.method)
            assertEquals(path, firstRequest?.target)
            val firstVariable = firstPage.items.single()
            assertEquals("FIRST", firstVariable.variable)
            assertEquals(contextId, firstVariable.contextId)
            assertEquals(OffsetDateTime.parse(createdAt), firstVariable.createdAt)
            assertEquals(token, firstPage.nextPageToken)

            val secondPage = client.listEnvironmentVariablesFromContext(contextId, firstPage.nextPageToken)
                .blockingSingle()
            assertEquals("$path?page-token=page%20%2B%20token", server.takeRequest(1, SECONDS)?.target)
            assertEquals("SECOND", secondPage.items.single().variable)
            assertNull(secondPage.nextPageToken)
        }
    }

    listOf(
        "null",
        "{}",
        """{"items":null}""",
        """{"items":{}}""",
        """{"items":[null]}""",
        """{"items":[],"next_page_token":false}""",
        """{"items":[],"next_page_token":123}"""
    ).forEach { body ->
        test("rejects a context environment variable page with body $body") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = body))
                server.contextClient().listEnvironmentVariablesFromContext(contextId).test()
                    .assertFailure(JsonParseException::class.java)
            }
        }
    }

    listOf("""{"items":[]}""", """{"items":[],"next_page_token":null}""").forEach { body ->
        test("accepts an empty context environment variable page with body $body") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = body))
                server.contextClient().listEnvironmentVariablesFromContext(contextId).test()
                    .assertResult(EnvironmentVariableListResponse(emptyList(), null))
            }
        }
    }

    test("rejects a context environment variable with an invalid creation timestamp") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = variablePage("VAR", "invalid-timestamp", "null")))

            server.contextClient().listEnvironmentVariablesFromContext(contextId).test()
                .assertFailure(DateTimeParseException::class.java)
        }
    }

    test("exposes the HTTP status and body when the context is missing") {
        val body = """{"message":"Context not found"}"""
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 404, body = body))

            server.contextClient().listEnvironmentVariablesFromContext(contextId).test()
                .assertNoValues()
                .assertNotComplete()
                .assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})

private fun MockWebServer.contextClient() =
    CircleCIAPIClient("test-token", url("/api/").toString()).clientV2()

private fun variablePage(name: String, createdAt: String, tokenJson: String) = """
    {
      "items": [{
        "variable": "$name",
        "context_id": "context-id",
        "created_at": "$createdAt",
        "updated_at": "2025-01-03T04:05:06.123456Z"
      }],
      "next_page_token": $tokenJson
    }
""".trimIndent()
