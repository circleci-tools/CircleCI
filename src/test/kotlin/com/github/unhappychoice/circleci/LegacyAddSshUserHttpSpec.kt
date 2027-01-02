package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

@Suppress("DEPRECATION")
object LegacyAddSshUserHttpSpec : Spek({
  fun checkEndpoint(path: String, addSshUser: (CircleCIAPIClient) -> Observable<Build>) {
    test("POST $path sends an empty body and returns the updated build") {
      MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = """{"build_num":42,"status":"running"}"""))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        val build = addSshUser(client).blockingSingle()

        assertEquals(42, build.buildNum)
        assertEquals("running", build.status)
        assertEquals(1, server.requestCount)
        val request = checkNotNull(server.takeRequest(5, SECONDS))
        assertEquals("POST", request.method)
        assertEquals(path, request.target)
        assertEquals(0L, request.bodySize)
      }
    }

    test("POST $path preserves the HTTP 403 response without emitting a build") {
      MockWebServer().use { server ->
        server.start()
        val body = """{"message":"Forbidden"}"""
        server.enqueue(MockResponse(code = 403, body = body))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        addSshUser(client).test().assertNoValues().assertNotComplete().assertError { error ->
          error is HttpException && error.code() == 403 && error.response()?.errorBody()?.string() == body
        }
      }
    }
  }

  checkEndpoint("/api/v1/project/owner/repo/42/ssh-users") {
    it.client().addSSHUser("owner", "repo", 42)
  }
  checkEndpoint("/api/v1.1/project/bitbucket/owner/repo/42/ssh-users") {
    it.client1_1().addSSHUser("bitbucket", "owner", "repo", 42)
  }
})
