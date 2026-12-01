package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException

@Suppress("DEPRECATION")
object LegacyHerokuKeyHttpSpec : Spek({
  fun checkEndpoint(version: String, addHerokuKey: (CircleCIAPIClient) -> Completable) {
    val path = "/api/$version/user/heroku-key"

    listOf(200, 204).forEach { status ->
      test("POST $path completes for an empty HTTP $status response") {
        MockWebServer().use { server ->
          server.start()
          server.enqueue(MockResponse(code = status))
          val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

          addHerokuKey(client).test().assertResult()

          assertEquals(1, server.requestCount)
          val request = server.takeRequest()
          assertEquals("POST", request.method)
          assertEquals(path, request.target)
          assertEquals("apikey=test-key", request.body?.utf8())
        }
      }
    }

    test("POST $path exposes HTTP 403 as an error") {
      MockWebServer().use { server ->
        server.start()
        val body = """{"message":"Forbidden"}"""
        server.enqueue(MockResponse(code = 403, body = body))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        addHerokuKey(client).test().assertNotComplete().assertError { error ->
          error is HttpException && error.code() == 403 && error.response()?.errorBody()?.string() == body
        }
      }
    }
  }

  checkEndpoint("v1") { it.client().addHerokuKey("test-key") }
  checkEndpoint("v1.1") { it.client1_1().addHerokuKey("test-key") }
})
