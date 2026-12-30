package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateEnvVarRequest
import com.google.gson.JsonParseException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.spekframework.spek2.Spek

object ProjectEnvironmentVariableValidationHttpSpec : Spek({
    val slug = "gh/example/project"
    val secret = "dummy-unmasked-secret"
    val valid = """{"name":"FIRST","value":"$secret"}"""

    fun assertRejected(body: String, request: (CircleCIAPIClientV2) -> Observable<*>) {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            request(client).test().assertNoValues().assertNotComplete().assertError { error ->
                error is JsonParseException && secret !in error.stackTraceToString()
            }
        }
    }

    mapOf(
        "a null record" to "null",
        "a missing name" to """{"value":"$secret"}""",
        "a null name" to """{"name":null,"value":"$secret"}""",
        "a non-string name" to """{"name":123,"value":"$secret"}""",
        "a missing value" to """{"name":"FIRST"}""",
        "a null value" to """{"name":"FIRST","value":null}""",
        "a non-string value" to """{"name":"FIRST","value":false}"""
    ).forEach { (description, body) ->
        test("lookup rejects $description") {
            assertRejected(body) { it.getProjectEnvironmentVariable(slug, "FIRST") }
        }

        test("creation rejects $description") {
            assertRejected(body) { it.createProjectEnvironmentVariable(slug, CreateEnvVarRequest("FIRST", secret)) }
        }

        test("listing rejects $description after a valid variable") {
            assertRejected("""{"items":[$valid,$body]}""") { it.getProjectEnvironmentVariables(slug) }
        }
    }

    listOf("null", "{}", """{"items":null}""").forEach { body ->
        test("listing rejects $body") {
            assertRejected(body) { it.getProjectEnvironmentVariables(slug) }
        }
    }
})
