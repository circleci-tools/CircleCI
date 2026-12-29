package com.github.unhappychoice.circleci

import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit.SECONDS

object ContextListingHttpSpec : Spek({
    val createdAt = "2025-01-02T03:04:05.042Z"

    test("lists an organization's contexts and follows the encoded page token") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = contextPage(createdAt)))
            server.enqueue(MockResponse(body = """{"items":[],"next_page_token":null}"""))
            val client = server.contextListingClient()

            val firstPage = client.listContexts(null, "gh/example", "organization").blockingSingle()
            val firstRequest = server.takeRequest(1, SECONDS)
            val firstTarget = "/api/v2/context?owner-slug=gh%2Fexample&owner-type=organization"
            assertEquals("GET", firstRequest?.method)
            assertEquals(firstTarget, firstRequest?.target)
            val context = firstPage.items.single()
            assertEquals("context-id", context.id)
            assertEquals("shared", context.name)
            assertEquals(OffsetDateTime.parse(createdAt), context.createdAt)
            assertEquals("page + token", firstPage.nextPageToken)

            val lastPage = client.listContexts(null, "gh/example", "organization", firstPage.nextPageToken)
                .blockingSingle()
            assertEquals("$firstTarget&page-token=page%20%2B%20token", server.takeRequest(1, SECONDS)?.target)
            assertEquals(emptyList<Nothing>(), lastPage.items)
            assertNull(lastPage.nextPageToken)
        }
    }

    test("accepts an empty context page without a continuation token") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"items":[]}"""))

            val page = server.contextListingClient().listContexts("org-id", null, "organization").blockingSingle()

            assertEquals(emptyList<Nothing>(), page.items)
            assertNull(page.nextPageToken)
        }
    }

    mapOf(
        "a null page" to "null",
        "missing items" to "{}",
        "null items" to """{"items":null}""",
        "non-array items" to """{"items":{}}""",
        "a null context" to """{"items":[null]}""",
        "a non-object context" to """{"items":[42]}""",
        "a boolean token" to """{"items":[],"next_page_token":false}""",
        "a numeric token" to """{"items":[],"next_page_token":123}"""
    ).forEach { (variant, body) ->
        test("rejects $variant when listing contexts") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = body))

                server.contextListingClient().listContexts("org-id", null, "organization").test()
                    .assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    test("lists account contexts by ID with a continuation token") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = contextPage(createdAt)))

            server.contextListingClient().listContexts("account-id", null, "account", "page + token").blockingSingle()

            assertEquals(
                "/api/v2/context?owner-id=account-id&owner-type=account&page-token=page%20%2B%20token",
                server.takeRequest(1, SECONDS)?.target
            )
        }
    }

    mapOf(
        "no owner identifier" to Triple(null, null, null),
        "both owner identifiers" to Triple("org-id", "gh/example", "organization"),
        "an account slug" to Triple(null, "gh/example", "account")
    ).forEach { (variant, owner) ->
        test("rejects $variant before sending a request") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = contextPage(createdAt)))
                val (id, slug, type) = owner
                val client = server.contextListingClient()

                assertThrows(IllegalArgumentException::class.java) {
                    client.listContexts(id, slug, type).blockingSingle()
                }
                assertEquals(0, server.requestCount)
            }
        }
    }

    test("rejects an invalid context creation timestamp") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = contextPage("invalid-timestamp")))

            server.contextListingClient().listContexts("org-id", null, "organization").test()
                .assertFailure(DateTimeParseException::class.java)
        }
    }

    test("exposes the HTTP status and response body when the context owner is rejected") {
        val body = """{"message":"Invalid context owner"}"""
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 400, body = body))

            server.contextListingClient().listContexts("org-id", null, "organization").test()
                .assertNoValues()
                .assertNotComplete()
                .assertError { error ->
                    error is HttpException && error.code() == 400 && error.response()?.errorBody()?.string() == body
                }
            assertEquals(
                "/api/v2/context?owner-id=org-id&owner-type=organization",
                server.takeRequest(1, SECONDS)?.target
            )
        }
    }
})

private fun MockWebServer.contextListingClient() =
    CircleCIAPIClient("test-token", url("/api/").toString()).clientV2()

private fun contextPage(createdAt: String) = """
    {
      "items": [{"id": "context-id", "name": "shared", "created_at": "$createdAt"}],
      "next_page_token": "page + token"
    }
""".trimIndent()
