package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.MakeDecisionRequest
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.spekframework.spek2.Spek
import retrofit2.HttpException

object PolicyDecisionHttpSpec : Spek({
    test("makeDecision submits the configuration and metadata as JSON") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"status":"PASS"}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val input = """{"version":2.1}"""
            val payload = MakeDecisionRequest(input, mapOf("build_num" to 42, "branch" to "main"))

            client.makeDecision("owner-id", "config", payload).test().assertValue { it.status == "PASS" }
                .assertComplete().assertNoErrors()

            val request = server.takeRequest()
            val expectedBody = """{"input":"{\"version\":2.1}","metadata":{"build_num":42,"branch":"main"}}"""
            assertEquals("POST", request.method)
            assertEquals("/api/v2/owner/owner-id/context/config/decision", request.target)
            assertEquals(JsonParser.parseString(expectedBody), JsonParser.parseString(requireNotNull(request.body).utf8()))
        }
    }

    test("makeDecision preserves the HTTP status and body when the API rejects invalid input") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Invalid policy input"}"""
            server.enqueue(MockResponse(code = 400, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.makeDecision("owner-id", "config", MakeDecisionRequest("invalid", null))
                .test().assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 400 && error.response()?.errorBody()?.string() == body
                }
        }
    }

    test("replaces null policy values in decision logs") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            val policies = listOf(
                """{"require-tests":null,"require-tests":"package require_tests"}""",
                """[["require-tests",null],["require-tests","package require_tests"]]"""
            )
            policies.forEach { policyMap ->
                server.enqueue(MockResponse(body = """{"id":"decision-id","policies":$policyMap}"""))
                val result = client.getDecisionLog("owner-id", "config", "decision-id").blockingFirst()
                assertEquals(mapOf("require-tests" to "package require_tests"), result.policies)
            }
        }
    }

    test("rejects duplicate decision log policies with a previous non-null value") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"policies":{"require-tests":"rego","require-tests":null}}"""))
            client.getDecisionLog("owner-id", "config", "decision-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("replaces null decision log metadata values and preserves large numbers") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"metadata":{"build_num":null,"build_num":9223372036854775808}}"""))

            val metadata = client.getDecisionLog("owner-id", "config", "decision-id").blockingFirst().metadata
            assertEquals("9223372036854775808", assertInstanceOf(Number::class.java, metadata?.get("build_num")).toString())
        }
    }

    test("rejects duplicate decision log metadata with a previous non-null value") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"metadata":{"build_num":2,"build_num":null}}"""))

            client.getDecisionLog("owner-id", "config", "decision-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("rejects decision log metadata with a scalar value instead of a map") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"metadata":42}"""))
            client.getDecisionLog("owner-id", "config", "decision-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }
})
