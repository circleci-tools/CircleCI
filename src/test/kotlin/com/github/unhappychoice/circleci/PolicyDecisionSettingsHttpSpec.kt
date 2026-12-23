package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.PatchDecisionSettingsRequest
import com.github.unhappychoice.circleci.v2.response.DecisionSettings
import com.google.gson.JsonParser
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException

object PolicyDecisionSettingsHttpSpec : Spek({
    val path = "/api/v2/owner/owner-id/context/config/decision/settings"

    listOf(
        "{}" to null,
        """{"enabled":false}""" to false,
        """{"enabled":true}""" to true
    ).forEach { (body, enabled) ->
        test("getDecisionSettings returns enabled=$enabled for $body") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = body))
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                client.getDecisionSettings("owner-id", "config").test().assertResult(DecisionSettings(enabled))

                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals(path, request.target)
            }
        }

        test("setDecisionSettings sends false and returns enabled=$enabled for $body") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = body))
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                client.setDecisionSettings("owner-id", "config", PatchDecisionSettingsRequest(false))
                    .test().assertResult(DecisionSettings(enabled))

                val request = server.takeRequest()
                assertEquals("PATCH", request.method)
                assertEquals(path, request.target)
                val expectedBody = JsonParser.parseString("""{"enabled":false}""")
                assertEquals(expectedBody, JsonParser.parseString(requireNotNull(request.body).utf8()))
            }
        }
    }

    test("setDecisionSettings preserves the status and body of a forbidden update") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Forbidden"}"""
            server.enqueue(MockResponse(code = 403, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.setDecisionSettings("owner-id", "config", PatchDecisionSettingsRequest(true))
                .test().assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 403 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})
