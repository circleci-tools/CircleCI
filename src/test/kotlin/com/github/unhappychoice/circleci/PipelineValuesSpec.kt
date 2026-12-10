package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.PipelineValues
import com.github.unhappychoice.circleci.v2.response.PipelineValuesAdapter
import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpServer
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.net.InetSocketAddress

object PipelineValuesSpec : Spek({
    test("clientV2 creates a client without a custom base URL") {
        assertNotNull(CircleCIAPIClient("test-token").clientV2())
    }

    test("getPipelineValuesById decodes top-level keys and their value types") {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/api/v2/pipeline/pipeline-id/values") { exchange ->
                val body = """{"some.key":"some-value","different.key":true,"replicas":2,"marker":9007199254740993,"large":9223372036854775808}"""
                    .toByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()

            val client = CircleCIAPIClient("test-token").clientV2("http://127.0.0.1:${server.address.port}/api/v2/")
            val values = client.getPipelineValuesById("pipeline-id").blockingFirst().values
            assertEquals(setOf("some.key", "different.key", "replicas", "marker", "large"), values.keys)
            assertEquals("some-value", values["some.key"])
            assertEquals(true, values["different.key"])
            assertEquals("2", assertInstanceOf(Number::class.java, values["replicas"]).toString())
            assertEquals("9007199254740993", assertInstanceOf(Number::class.java, values["marker"]).toString())
            assertEquals("9223372036854775808", assertInstanceOf(Number::class.java, values["large"]).toString())
        } finally {
            server.stop(0)
        }
    }

    test("getPipelineValuesById does not expose sensitive values through toString") {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/api/v2/pipeline/pipeline-id/values") { exchange ->
                val body = """{"deploy_token":"dummy-secret"}""".toByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()

            val client = CircleCIAPIClient("test-token").clientV2("http://127.0.0.1:${server.address.port}/api/v2/")
            val pipelineValues = client.getPipelineValuesById("pipeline-id").blockingFirst()
            assertEquals("dummy-secret", pipelineValues.values["deploy_token"])
            assertEquals(false, pipelineValues.toString().contains("dummy-secret"))
        } finally {
            server.stop(0)
        }
    }

    test("getPipelineValuesById rejects duplicate keys without exposing the decoded key") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"replicas\nmarker":2,"replicas\nmarker":3}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getPipelineValuesById("pipeline-id").test()
                .assertFailure(JsonSyntaxException::class.java)
                .assertError { error -> error.message == "duplicate key" }
        }
    }

    test("getPipelineValuesById retains explicit null values") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"marker":null}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val values = client.getPipelineValuesById("pipeline-id").blockingFirst().values
            assertTrue(values.containsKey("marker"))
            assertNull(values["marker"])
            assertEquals(listOf<String?>(null), values.values.map { it?.javaClass?.name })
        }
    }

    test("getPipelineValuesById replaces null values without losing numeric precision") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"marker":null,"marker":9223372036854775808}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val values = client.getPipelineValuesById("pipeline-id").blockingFirst().values
            assertEquals("9223372036854775808", assertInstanceOf(Number::class.java, values["marker"]).toString())
        }
    }

    test("getPipelineValuesById rejects single-quoted keys") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{'replicas':2}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getPipelineValuesById("pipeline-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("getPipelineValuesById rejects an array in place of an object") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """[["replicas",2]]"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getPipelineValuesById("pipeline-id").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("serializes pipeline values as a flat object") {
        val json = PipelineValuesAdapter().toJson(PipelineValues(mapOf("replicas" to 2)))
        assertEquals("""{"replicas":2}""", json)
    }

    test("round-trips root keys and integers beyond the Long range") {
        val adapter = PipelineValuesAdapter()
        val json = """{"replicas":2,"values":{"marker":true},"large":9223372036854775808}"""
        val decoded = adapter.fromJson(json)
        val encoded = adapter.toJson(decoded)

        assertEquals(json, encoded)
        assertEquals(decoded, adapter.fromJson(encoded))
    }

    test("getPipelineValuesById reports malformed JSON as a decoding error") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"replicas":"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getPipelineValuesById("pipeline-id").test()
                .assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("getPipelineValuesById exposes the HTTP status and body for a missing pipeline") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Pipeline not found"}"""
            server.enqueue(MockResponse(code = 404, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getPipelineValuesById("pipeline-id").test()
                .assertNoValues()
                .assertNotComplete()
                .assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})
