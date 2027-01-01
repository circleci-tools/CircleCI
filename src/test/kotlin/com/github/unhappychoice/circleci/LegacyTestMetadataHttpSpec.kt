package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.TestMetadata
import com.github.unhappychoice.circleci.v1.response.TestMetadataResponse
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyTestMetadataHttpSpec : Spek({
  fun checkMetadata(version: String, fetch: (CircleCIAPIClient) -> Observable<TestMetadataResponse>) {
    test("$version accepts an empty tests array") {
      withMetadataResponse("""{"tests":[]}""") { client ->
        assertEquals(emptyList<TestMetadata>(), fetch(client).blockingSingle().tests)
      }
    }

    test("$version preserves missing and null test fields") {
      val json = """{"tests":[{"name":"example","message":null,"run_time":0.5}]}"""
      withMetadataResponse(json) { client ->
        val expected = TestMetadata(null, null, null, 0.5, null, "example", null)
        assertEquals(expected, fetch(client).blockingSingle().tests.single())
      }
    }

    mapOf(
      "null" to "test metadata",
      "{}" to "tests",
      """{"tests":null}""" to "tests",
      """{"tests":{}}""" to "tests",
      """{"tests":[{},null]}""" to "tests[1]"
    ).forEach { (json, field) ->
      test("$version rejects $json without emitting metadata") {
        withMetadataResponse(json) { client ->
          fetch(client).test().assertNoValues().assertNotComplete().assertError {
            it is JsonSyntaxException && it.message.orEmpty().contains(field)
          }
        }
      }
    }
  }

  checkMetadata("v1") { it.client().getTestMetadata("owner", "repo", 42) }
  checkMetadata("v1.1") { it.client1_1().getTestMetadata("github", "owner", "repo", 42) }
})

private fun withMetadataResponse(json: String, test: (CircleCIAPIClient) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = json))
    test(CircleCIAPIClient("test-token", server.url("/api/").toString()))
  }
}
