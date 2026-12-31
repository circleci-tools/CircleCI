package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException

@Suppress("DEPRECATION")
object LegacyBuildActionsHttpSpec : Spek({
  fun checkActions(
    path: String,
    retry: (CircleCIAPIClient) -> Observable<Build>,
    cancel: (CircleCIAPIClient) -> Observable<Build>
  ) {
    test("POST $path/retry returns the new build and its original build number") {
      val response = MockResponse(body = """{"build_num":43,"retry_of":42}""")
      withBuildAction("$path/retry", response) { client ->
        val build = retry(client).blockingSingle()
        assertEquals(43, build.buildNum)
        assertEquals(42, build.retryOf)
      }
    }

    test("POST $path/retry preserves the HTTP 410 response for a retired endpoint") {
      val body = """{"message":"Gone"}"""
      withBuildAction("$path/retry", MockResponse(code = 410, body = body)) { client ->
        retry(client).test().assertNoValues().assertNotComplete().assertError { error ->
          error is HttpException && error.code() == 410 && error.response()?.errorBody()?.string() == body
        }
      }
    }

    test("POST $path/cancel returns the canceled build") {
      val response = MockResponse(body = """{"build_num":42,"canceled":true}""")
      withBuildAction("$path/cancel", response) { client ->
        val build = cancel(client).blockingSingle()
        assertEquals(42, build.buildNum)
        assertEquals(true, build.canceled)
      }
    }
  }

  checkActions(
    "/api/v1/project/owner/repo/42",
    retry = { it.client().retryBuild("owner", "repo", 42) },
    cancel = { it.client().cancelBuild("owner", "repo", 42) }
  )
  checkActions(
    "/api/v1.1/project/github/owner/repo/42",
    retry = { it.client1_1().retryBuild("github", "owner", "repo", 42) },
    cancel = { it.client1_1().cancelBuild("github", "owner", "repo", 42) }
  )
})

private fun withBuildAction(path: String, response: MockResponse, test: (CircleCIAPIClient) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(response)
    test(CircleCIAPIClient("test-token", server.url("/api/").toString()))
    assertEquals(1, server.requestCount)
    val request = server.takeRequest()
    assertEquals("POST", request.method)
    assertEquals(path, request.target)
  }
}
