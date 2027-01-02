package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.TriggerNewBuildWithBranchRequest
import com.github.unhappychoice.circleci.v1.response.Build
import com.google.gson.JsonParser
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

@Suppress("DEPRECATION")
object LegacyBranchBuildHttpSpec : Spek({
  val branch = "feature/deploy"
  val request = TriggerNewBuildWithBranchRequest(
    revision = "abc123",
    parallel = 2,
    buildParameters = mapOf("deploy" to true)
  )

  fun checkBranchBuild(projectPath: String, trigger: (CircleCIAPIClient) -> Observable<Build>) {
    val path = "$projectPath/tree/feature%2Fdeploy"

    test("POST $path sends build options and returns the queued build") {
      val response = """{"build_num":42,"branch":"feature/deploy","status":"queued"}"""
      withBranchBuildResponse(MockResponse(body = response)) { client, server ->
        val build = trigger(client).blockingSingle()
        val post = checkNotNull(server.takeRequest(5, SECONDS))
        assertEquals("POST", post.method)
        assertEquals(path, post.target)
        val expected = """{"revision":"abc123","parallel":2,"build_parameters":{"deploy":true}}"""
        assertEquals(JsonParser.parseString(expected), JsonParser.parseString(checkNotNull(post.body).utf8()))
        assertEquals(42, build.buildNum)
        assertEquals(branch, build.branch)
        assertEquals("queued", build.status)
      }
    }

    test("POST $path propagates a missing branch error without emitting a build") {
      val body = """{"message":"Branch not found"}"""
      withBranchBuildResponse(MockResponse(code = 404, body = body)) { client, _ ->
        trigger(client).test().assertNoValues().assertNotComplete().assertError { error ->
          error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
        }
      }
    }
  }

  checkBranchBuild("/api/v1/project/owner/repo") {
    it.client().triggerNewBuildWithBranch("owner", "repo", branch, request)
  }
  checkBranchBuild("/api/v1.1/project/github/owner/repo") {
    it.client1_1().triggerNewBuildWithBranch("github", "owner", "repo", branch, request)
  }
})

private fun withBranchBuildResponse(response: MockResponse, test: (CircleCIAPIClient, MockWebServer) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(response)
    test(CircleCIAPIClient("test-token", server.url("/api/").toString()), server)
  }
}
