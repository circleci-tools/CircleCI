package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Artifact
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyArtifactDecodingSpec : Spek({
  val complete = JsonObject().apply {
    addProperty("node_index", 0)
    addProperty("path", "tmp/report.xml")
    addProperty("pretty_path", "report.xml")
    addProperty("url", "https://example.com/report.xml")
  }

  fun checkRoute(name: String, request: (CircleCIAPIClient) -> Observable<List<Artifact>>) {
    fun rejects(description: String, body: String) {
      test("$name rejects $description without emitting a list") {
        MockWebServer().use { server ->
          server.start()
          server.enqueue(MockResponse(body = body))
          val client = CircleCIAPIClient("test-token", server.url("/api/").toString())
          request(client).test().assertFailure(JsonSyntaxException::class.java)
        }
      }
    }

    rejects("a null entry", "[$complete,null,$complete]")
    complete.keySet().forEach { field ->
      val missing = complete.deepCopy().apply { remove(field) }
      val explicitNull = complete.deepCopy().apply { add(field, null) }
      rejects("missing $field", "[$complete,$missing]")
      rejects("null $field", "[$explicitNull,$complete]")
    }
  }

  checkRoute("V1 getArtifacts") { it.client().getArtifacts("org", "project", 42) }
  checkRoute("V1 getLatestArtifacts") { it.client().getLatestArtifacts("org", "project") }
  checkRoute("V1.1 getArtifacts") { it.client1_1().getArtifacts("github", "org", "project", 42) }
  checkRoute("V1.1 getLatestArtifacts") { it.client1_1().getLatestArtifacts("github", "org", "project") }
})
