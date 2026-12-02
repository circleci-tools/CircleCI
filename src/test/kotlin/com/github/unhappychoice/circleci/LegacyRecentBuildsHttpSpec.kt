package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyRecentBuildsHttpSpec : Spek({
  fun checkLimit(version: String, limit: Int, recentBuilds: (CircleCIAPIClient) -> Observable<List<Build>>) {
    test("GET /api/$version/recent-builds sends limit=$limit") {
      MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = "[]"))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        recentBuilds(client).blockingSingle()

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/$version/recent-builds", request.url.encodedPath)
        assertEquals(limit.toString(), request.url.queryParameter("limit"))
      }
    }
  }

  checkLimit("v1", 20) { it.client().getRecentBuilds() }
  checkLimit("v1", 30) { it.client().getRecentBuilds(limit = 30) }
  checkLimit("v1.1", 20) { it.client1_1().getRecentBuilds() }
  checkLimit("v1.1", 30) { it.client1_1().getRecentBuilds(limit = 30) }
})
