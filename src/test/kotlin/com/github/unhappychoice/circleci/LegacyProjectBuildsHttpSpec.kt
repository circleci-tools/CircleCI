package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyProjectBuildsHttpSpec : Spek({
  fun checkPage(path: String, limit: Int, offset: Int = 0, builds: (CircleCIAPIClient) -> Observable<List<Build>>) {
    test("GET /api/$path sends offset=$offset and limit=$limit") {
      MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = "[]"))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        builds(client).blockingSingle()

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/$path", request.url.encodedPath)
        assertEquals(offset.toString(), request.url.queryParameter("offset"))
        assertEquals(limit.toString(), request.url.queryParameter("limit"))
      }
    }
  }

  val v1Project = "v1/project/owner/repo"
  val v11Project = "v1.1/project/github/owner/repo"

  checkPage(v1Project, 20) { it.client().getProjectBuilds("owner", "repo") }
  checkPage(v1Project, 30) { it.client().getProjectBuilds("owner", "repo", limit = 30) }
  checkPage(v1Project, 20, offset = 40) { it.client().getProjectBuilds("owner", "repo", offset = 40) }
  checkPage("$v1Project/tree/main", 20) { it.client().getBranchBuilds("owner", "repo", "main") }
  checkPage("$v1Project/tree/main", 30) { it.client().getBranchBuilds("owner", "repo", "main", limit = 30) }
  checkPage("$v1Project/tree/main", 20, offset = 40) { it.client().getBranchBuilds("owner", "repo", "main", offset = 40) }

  checkPage(v11Project, 20) { it.client1_1().getProjectBuilds("github", "owner", "repo") }
  checkPage(v11Project, 30) { it.client1_1().getProjectBuilds("github", "owner", "repo", limit = 30) }
  checkPage(v11Project, 20, offset = 40) { it.client1_1().getProjectBuilds("github", "owner", "repo", offset = 40) }
  checkPage("$v11Project/tree/main", 20) { it.client1_1().getBranchBuilds("github", "owner", "repo", "main") }
  checkPage("$v11Project/tree/main", 30) { it.client1_1().getBranchBuilds("github", "owner", "repo", "main", limit = 30) }
  checkPage("$v11Project/tree/main", 20, offset = 40) { it.client1_1().getBranchBuilds("github", "owner", "repo", "main", offset = 40) }
})
