package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

@Suppress("DEPRECATION")
object LegacyBuildDetailsHttpSpec : Spek({
  fun checkBuild(path: String, getBuild: (CircleCIAPIClient) -> Observable<Build>) {
    test("GET $path decodes commit details and failed step actions") {
      val json = """
        {
          "build_num": 42,
          "canceler": {"login": "bob"},
          "all_commit_details": [{"commit": "abc123", "author_login": "alice"}],
          "steps": [{"name": "Test", "actions": [{"exit_code": 1, "status": "failed"}]}]
        }
      """.trimIndent()
      withBuildResponse(json) { client, server ->
        val build = getBuild(client).blockingSingle()
        val request = checkNotNull(server.takeRequest(5, SECONDS))
        assertEquals("GET", request.method)
        assertEquals(path, request.target)
        assertEquals(42, build.buildNum)
        assertEquals("bob", build.canceler?.login)
        val commit = checkNotNull(build.allCommitDetails).single()
        assertEquals("abc123", commit.commit)
        assertEquals("alice", commit.authorLogin)
        val step = checkNotNull(build.steps).single()
        assertEquals("Test", step.name)
        val action = step.actions.single()
        assertEquals(1, action.exitCode)
        assertEquals("failed", action.status)
      }
    }

    test("GET $path rejects a non-numeric action exit code without emitting a partial build") {
      val json = """{"build_num":42,"steps":[{"name":"Test","actions":[{"exit_code":"invalid"}]}]}"""
      withBuildResponse(json) { client, _ ->
        getBuild(client).test().assertFailure(JsonSyntaxException::class.java)
      }
    }
  }

  checkBuild("/api/v1/project/owner/repo/42") { it.client().getBuild("owner", "repo", 42) }
  checkBuild("/api/v1.1/project/github/owner/repo/42") { it.client1_1().getBuild("github", "owner", "repo", 42) }
})

private fun withBuildResponse(json: String, test: (CircleCIAPIClient, MockWebServer) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = json))
    test(CircleCIAPIClient("test-token", server.url("/api/").toString()), server)
  }
}
