package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.AddEnvironmentVariableRequest
import com.github.unhappychoice.circleci.v1.response.EnvironmentVariable
import com.google.gson.JsonParseException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyEnvironmentVariableHttpSpec : Spek({
  val name = "DEPLOY_TOKEN"
  val request = AddEnvironmentVariableRequest(name, "request-secret")
  val masked = EnvironmentVariable(name, "xxxx1234")
  val valid = """{"name":"$name","value":"xxxx1234","extra":{}}"""
  val invalid = mapOf(
    "missing name" to """{"value":"response-secret"}""",
    "null name" to """{"name":null,"value":"response-secret"}""",
    "numeric name" to """{"name":123,"value":"response-secret"}""",
    "missing value" to """{"name":"$name"}""",
    "null value" to """{"name":"$name","value":null}""",
    "boolean value" to """{"name":"$name","value":true}""",
    "object value" to """{"name":"$name","value":{"key":"response-secret"}}""",
    "null variable" to "null"
  )

  fun <T : Any> checkEndpoint(
    endpoint: String,
    expected: T,
    body: (String) -> String = { it },
    call: (CircleCIAPIClient) -> Observable<T>
  ) {
    test("$endpoint preserves masked values and redacts diagnostics") {
      withVariableResponse(body(valid)) { client ->
        val result = call(client).blockingSingle()
        assertEquals(expected, result)
        assertFalse(result.toString().contains(masked.value))
      }
    }

    invalid.forEach { (problem, json) ->
      test("$endpoint rejects $problem before emission") {
        withVariableResponse(body(json)) { client ->
          call(client).test().assertNoValues().assertNotComplete().assertError { error ->
            error is JsonParseException && !error.stackTraceToString().contains("secret")
          }
        }
      }
    }
  }

  checkEndpoint("v1 lookup", masked) { it.client().getEnvironmentVariable("org", "repo", name) }
  checkEndpoint("v1 creation", masked) { it.client().addEnvironmentVariable("org", "repo", request) }
  checkEndpoint("v1 listing", listOf(masked, masked), { "[$valid,$it]" }) {
    it.client().getEnvironmentVariables("org", "repo")
  }
  checkEndpoint("v1.1 lookup", masked) { it.client1_1().getEnvironmentVariable("github", "org", "repo", name) }
  checkEndpoint("v1.1 creation", masked) { it.client1_1().addEnvironmentVariable("github", "org", "repo", request) }
  checkEndpoint("v1.1 listing", listOf(masked, masked), { "[$valid,$it]" }) {
    it.client1_1().getEnvironmentVariables("github", "org", "repo")
  }
})

private fun withVariableResponse(body: String, check: (CircleCIAPIClient) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = body))
    check(CircleCIAPIClient("test-token", server.url("/api/").toString()))
  }
}
