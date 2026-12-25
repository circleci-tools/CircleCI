package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import com.github.unhappychoice.circleci.v1.response.Project
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyProjectListingHttpSpec : Spek({
  val listings = mapOf<String, (CircleCIAPIClient) -> Observable<List<Project>>>(
    "v1" to { it.client().getProjects() },
    "v1.1" to { it.client1_1().getProjects() }
  )

  listings.forEach { (version, getProjects) ->
    test("$version getProjects preserves project fields when branches is omitted") {
      val fixture = checkNotNull(Project::class.java.getResource("/com/github/unhappychoice/circleci/json/projects_without_branches.json"))
      withLegacyResponse("/api/$version/projects", fixture.readText()) { client ->
        val expected = Project(null, 1, "test-project", "test", "https://example.com/test/test-project")
        assertEquals(listOf(expected), getProjects(client).blockingSingle())
      }
    }
  }

  fun checkMalformedPage(path: String, getBuilds: (CircleCIAPIClient) -> Observable<List<Build>>) {
    test("GET $path rejects an invalid second build number without emitting a partial page") {
      val body = """[{"build_num":42},{"build_num":"invalid"}]"""
      withLegacyResponse("/api/$path?offset=0&limit=20", body) { client ->
        getBuilds(client).test().assertFailure(JsonSyntaxException::class.java)
      }
    }
  }

  checkMalformedPage("v1/project/test/test-project") { it.client().getProjectBuilds("test", "test-project") }
  checkMalformedPage("v1/project/test/test-project/tree/main") {
    it.client().getBranchBuilds("test", "test-project", "main")
  }
  checkMalformedPage("v1.1/project/github/test/test-project") {
    it.client1_1().getProjectBuilds("github", "test", "test-project")
  }
  checkMalformedPage("v1.1/project/github/test/test-project/tree/main") {
    it.client1_1().getBranchBuilds("github", "test", "test-project", "main")
  }

  test("v1 lists builds for a known branch with default pagination") {
    assertBranchBuild("/api/v1/project/test/test-project/tree/main?offset=0&limit=20") {
      it.client().getBranchBuilds("test", "test-project", "main")
    }
  }

  test("v1.1 lists builds for a known branch with default pagination") {
    assertBranchBuild("/api/v1.1/project/github/test/test-project/tree/main?offset=0&limit=20") {
      it.client1_1().getBranchBuilds("github", "test", "test-project", "main")
    }
  }
})

private fun assertBranchBuild(path: String, getBuilds: (CircleCIAPIClient) -> Observable<List<Build>>) {
  val body = """[{"branch":"main","build_num":42,"workflows":{"job_name":"test","workflow_name":"verify"}}]"""
  withLegacyResponse(path, body) { client ->
    val build = getBuilds(client).blockingSingle().single()
    assertEquals("main", build.branch)
    assertEquals(42, build.buildNum)
    val workflow = checkNotNull(build.workflows)
    assertEquals("test", workflow.jobName)
    assertEquals("verify", workflow.workflowName)
  }
}

private fun withLegacyResponse(path: String, body: String, test: (CircleCIAPIClient) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(headers = headersOf("Content-Type", "application/json"), body = body))
    test(CircleCIAPIClient("test-token", server.url("/api/").toString()))
    assertEquals(1, server.requestCount)
    val request = server.takeRequest()
    assertEquals("GET", request.method)
    assertEquals(path, request.target)
  }
}
