package com.github.unhappychoice.circleci

import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

object PipelineConfigHttpSpec : Spek({
    test("getPipelineConfigById decodes all four YAML fields and redacts them from toString") {
        val body = """
            {
              "source": "version: 2.1\ncredential: dummy-source-token\n",
              "compiled": "version: 2\ncredential: dummy-compiled-token\n",
              "setup-config": "setup: true\ncredential: dummy-setup-token\n",
              "compiled-setup-config": "setup: true\ncredential: dummy-compiled-setup-token\n"
            }
        """.trimIndent()

        withConfigResponse(MockResponse(body = body)) { client, server ->
            val config = client.getPipelineConfigById("pipeline-id").blockingSingle()
            assertEquals("version: 2.1\ncredential: dummy-source-token\n", config.source)
            assertEquals("version: 2\ncredential: dummy-compiled-token\n", config.compiled)
            assertEquals("setup: true\ncredential: dummy-setup-token\n", config.setupConfig)
            assertEquals("setup: true\ncredential: dummy-compiled-setup-token\n", config.compiledSetupConfig)
            assertEquals(
                "PipelineConfig(source=[REDACTED], compiled=[REDACTED], " +
                    "setupConfig=[REDACTED], compiledSetupConfig=[REDACTED])",
                config.toString()
            )
            val request = server.takeRequest(1, SECONDS)
            assertEquals("GET", request?.method)
            assertEquals("/api/v2/pipeline/pipeline-id/config", request?.target)
        }
    }

    test("getPipelineConfigById accepts empty configurations without setup fields") {
        val body = """{"source":"","compiled":""}"""

        withConfigResponse(MockResponse(body = body)) { client, _ ->
            val config = client.getPipelineConfigById("pipeline-id").blockingSingle()
            assertEquals("", config.source)
            assertEquals("", config.compiled)
            assertNull(config.setupConfig)
            assertNull(config.compiledSetupConfig)
        }
    }

    mapOf(
        "an array response" to """["dummy-token"]""",
        "missing source" to """{"compiled":"dummy-token"}""",
        "null source" to """{"source":null,"compiled":"dummy-token"}""",
        "object source" to """{"source":{},"compiled":"dummy-token"}""",
        "missing compiled" to """{"source":"dummy-token"}""",
        "null compiled" to """{"source":"dummy-token","compiled":null}""",
        "numeric compiled" to """{"source":"dummy-token","compiled":42}"""
    ).forEach { (description, body) ->
        test("getPipelineConfigById rejects $description without exposing configuration contents") {
            withConfigResponse(MockResponse(body = body)) { client, _ ->
                client.getPipelineConfigById("pipeline-id").test()
                    .assertNoValues()
                    .assertNotComplete()
                    .assertError { it is JsonSyntaxException && !it.stackTraceToString().contains("dummy-token") }
            }
        }
    }

    test("getPipelineConfigById exposes the HTTP status and body for a missing pipeline") {
        val body = """{"message":"Pipeline not found"}"""

        withConfigResponse(MockResponse(code = 404, body = body)) { client, _ ->
            client.getPipelineConfigById("pipeline-id").test()
                .assertNoValues()
                .assertNotComplete()
                .assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})

private fun withConfigResponse(response: MockResponse, test: (CircleCIAPIClientV2, MockWebServer) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(response)
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
        test(client, server)
    }
}
