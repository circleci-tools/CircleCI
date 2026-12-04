package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException

@Suppress("DEPRECATION")
object LegacyProjectDeletionHttpSpec : Spek({
  val userName = "example-org"
  val project = "example-project"
  val vcsType = "github"
  val fingerprint = "example-fingerprint"
  val environmentVariable = "MY_VAR"
  val v1 = "/api/v1/project/$userName/$project"
  val v1_1 = "/api/v1.1/project/$vcsType/$userName/$project"

  fun checkEndpoint(path: String, delete: (CircleCIAPIClient) -> Completable) {
    listOf(200, 204).forEach { status ->
      test("DELETE $path completes when awaiting an empty HTTP $status response") {
        MockWebServer().use { server ->
          server.start()
          server.enqueue(MockResponse(code = status))
          val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

          runBlocking { delete(client).await() }

          assertEquals(1, server.requestCount)
          val request = server.takeRequest()
          assertEquals("DELETE", request.method)
          assertEquals(path, request.target)
        }
      }
    }

    test("DELETE $path propagates HTTP 403") {
      MockWebServer().use { server ->
        server.start()
        val body = """{"message":"Forbidden"}"""
        server.enqueue(MockResponse(code = 403, body = body))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        delete(client).test().assertNotComplete().assertError { error ->
          error is HttpException && error.code() == 403 && error.response()?.errorBody()?.string() == body
        }
      }
    }
  }

  checkEndpoint("$v1/build-cache") { it.client().deleteCache(userName, project) }
  checkEndpoint("$v1/checkout-key/$fingerprint") { it.client().deleteCheckoutKey(userName, project, fingerprint) }
  checkEndpoint("$v1/envvar/$environmentVariable") { it.client().deleteEnvironmentVariable(userName, project, environmentVariable) }

  checkEndpoint("$v1_1/build-cache") { it.client1_1().deleteCache(vcsType, userName, project) }
  checkEndpoint("$v1_1/checkout-key/$fingerprint") { it.client1_1().deleteCheckoutKey(vcsType, userName, project, fingerprint) }
  checkEndpoint("$v1_1/envvar/$environmentVariable") {
    it.client1_1().deleteEnvironmentVariable(vcsType, userName, project, environmentVariable)
  }
})
