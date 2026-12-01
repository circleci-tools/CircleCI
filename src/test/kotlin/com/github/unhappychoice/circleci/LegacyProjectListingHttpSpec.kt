package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Project
import com.sun.net.httpserver.HttpServer
import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.net.InetSocketAddress

@Suppress("DEPRECATION")
object LegacyProjectListingHttpSpec : Spek({
  val listings = mapOf<String, (CircleCIAPIClient) -> Observable<List<Project>>>(
    "v1" to { it.client().getProjects() },
    "v1.1" to { it.client1_1().getProjects() }
  )

  listings.forEach { (version, getProjects) ->
    test("$version getProjects preserves project fields when branches is omitted") {
      withProjectsResponse(version) { client ->
        val expected = Project(null, 1, "test-project", "test", "https://example.com/test/test-project")
        assertEquals(listOf(expected), getProjects(client).blockingSingle())
      }
    }
  }
})

private fun withProjectsResponse(version: String, test: (CircleCIAPIClient) -> Unit) {
  val body = checkNotNull(LegacyProjectListingHttpSpec::class.java.getResource("json/projects_without_branches.json")).readBytes()
  val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
  try {
    server.createContext("/api/$version/projects") { exchange ->
      exchange.responseHeaders.set("Content-Type", "application/json")
      exchange.sendResponseHeaders(200, body.size.toLong())
      exchange.responseBody.use { it.write(body) }
    }
    server.start()
    test(CircleCIAPIClient("test-token", "http://127.0.0.1:${server.address.port}/api/"))
  } finally {
    server.stop(0)
  }
}
