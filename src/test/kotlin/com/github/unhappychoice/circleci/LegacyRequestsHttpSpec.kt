package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import com.github.unhappychoice.circleci.v1.response.Project
import com.github.unhappychoice.circleci.v1.response.User
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyRequestsHttpSpec : Spek({
  fun checkRoutes(
    version: String,
    me: (CircleCIAPIClient) -> Observable<User>,
    projects: (CircleCIAPIClient) -> Observable<List<Project>>,
    defaultBuilds: (CircleCIAPIClient) -> Observable<List<Build>>,
    explicitBuilds: (CircleCIAPIClient) -> Observable<List<Build>>
  ) {
    group(version) {
      test("GET me has no query parameters") {
        val fixture = checkNotNull(User::class.java.getResource("/com/github/unhappychoice/circleci/json/me.json"))
        assertLegacyGet(version, "me", fixture.readText()) { assertEquals("test", me(it).blockingSingle().login) }
      }

      test("GET projects has no query parameters") {
        assertLegacyGet(version, "projects", "[]") { assertEquals(emptyList<Project>(), projects(it).blockingSingle()) }
      }

      test("GET recent-builds sends the default offset and limit") {
        assertLegacyGet(version, "recent-builds", "[]", mapOf("offset" to "0", "limit" to "20")) {
          assertEquals(emptyList<Build>(), defaultBuilds(it).blockingSingle())
        }
      }

      test("GET recent-builds sends the explicit offset and limit") {
        assertLegacyGet(version, "recent-builds", "[]", mapOf("offset" to "12", "limit" to "30")) {
          assertEquals(emptyList<Build>(), explicitBuilds(it).blockingSingle())
        }
      }
    }
  }

  checkRoutes(
    version = "v1",
    me = { it.client().getMe() },
    projects = { it.client().getProjects() },
    defaultBuilds = { it.client().getRecentBuilds() },
    explicitBuilds = { it.client().getRecentBuilds(offset = 12, limit = 30) }
  )

  checkRoutes(
    version = "v1.1",
    me = { it.client1_1().getMe() },
    projects = { it.client1_1().getProjects() },
    defaultBuilds = { it.client1_1().getRecentBuilds() },
    explicitBuilds = { it.client1_1().getRecentBuilds(offset = 12, limit = 30) }
  )
})

private fun assertLegacyGet(
  version: String,
  route: String,
  body: String,
  query: Map<String, String> = emptyMap(),
  call: (CircleCIAPIClient) -> Unit
) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = body))
    call(CircleCIAPIClient("test-token", server.url("/api/").toString()))

    assertEquals(1, server.requestCount)
    val request = server.takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/api/$version/$route", request.url.encodedPath)
    assertEquals(query.keys, request.url.queryParameterNames)
    query.forEach { (name, value) -> assertEquals(listOf(value), request.url.queryParameterValues(name)) }
  }
}
