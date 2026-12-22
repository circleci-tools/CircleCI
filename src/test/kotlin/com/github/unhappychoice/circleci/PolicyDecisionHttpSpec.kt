package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.MakeDecisionRequest
import com.google.gson.Gson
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

    test("makeDecision preserves numeric metadata and omits absent metadata in decoded requests") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val metadata = """{"build_num":42,"marker":9007199254740993,"ratio":0.1234567890123456789}"""
            listOf("""{"input":"{}","metadata":$metadata}""", """{"input":"{}"}""").forEach { json ->
                server.enqueue(MockResponse(body = """{"status":"PASS"}"""))
                val payload = Gson().fromJson(json, MakeDecisionRequest::class.java)
                assertEquals("MakeDecisionRequest(input=[REDACTED], metadata=[REDACTED])", payload.toString())

                client.makeDecision("owner-id", "config", payload).blockingFirst()

                assertEquals(json, requireNotNull(server.takeRequest().body).utf8())
            }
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

    test("rejects duplicate decision log metadata keys with a previous non-null value") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"metadata":{"marker":1,"marker":null}}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            client.getDecisionLog("owner-id", "config", "decision-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    listOf(
        "a nested object" to """{"nested":{"marker":1,"marker":null}}""",
        "an object inside an array" to """{"nested":[{"marker":1,"marker":null}]}"""
    ).forEach { (location, metadata) ->
        test("rejects duplicate decision log metadata keys in $location with a previous non-null value") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """{"metadata":$metadata}"""))
                val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

                client.getDecisionLog("owner-id", "config", "decision-id").test()
                    .assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    test("rejects a number in place of decision log metadata") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"metadata":42}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            client.getDecisionLog("owner-id", "config", "decision-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("getDecisionLog preserves explicit null entries in metadata") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"metadata":{"marker":null}}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            val result = client.getDecisionLog("owner-id", "config", "decision-id").blockingFirst()
            val metadata = requireNotNull(result.metadata)
            assertEquals(setOf("marker"), metadata.keys)
            assertEquals(listOf(null), metadata.values.map { it?.javaClass?.name })
        }
    }

    test("replaces null decision log metadata values without losing numeric precision") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"metadata":{"marker":null,"marker":9223372036854775808}}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            val metadata = client.getDecisionLog("owner-id", "config", "decision-id").blockingFirst().metadata
            assertEquals("9223372036854775808", assertInstanceOf(Number::class.java, metadata?.get("marker")).toString())
        }
    }

    test("replaces null nested decision log metadata values without losing numeric precision") {
        MockWebServer().use { server ->
            server.start()
            val nested = """{"marker":null,"marker":9223372036854775808}"""
            server.enqueue(MockResponse(body = """{"metadata":{"nested":$nested}}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            val metadata = client.getDecisionLog("owner-id", "config", "decision-id").blockingFirst().metadata
            val objectValue = assertInstanceOf(Map::class.java, metadata?.get("nested"))
            assertEquals("9223372036854775808", assertInstanceOf(Number::class.java, objectValue["marker"]).toString())
        }
    }

    test("preserves nested decision log metadata arrays and their value types") {
        MockWebServer().use { server ->
            server.start()
            val values = """[{"marker":null,"marker":9223372036854775808},[true,null,"main"],[]]"""
            server.enqueue(MockResponse(body = """{"metadata":{"nested":$values}}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            val metadata = client.getDecisionLog("owner-id", "config", "decision-id").blockingFirst().metadata
            val items = assertInstanceOf(List::class.java, metadata?.get("nested"))
            assertEquals(3, items.size)
            val objectValue = assertInstanceOf(Map::class.java, items[0])
            assertEquals("9223372036854775808", assertInstanceOf(Number::class.java, objectValue["marker"]).toString())
            assertEquals(listOf(true, null, "main"), items[1])
            assertEquals(emptyList<Any>(), items[2])
        }
    }
})
