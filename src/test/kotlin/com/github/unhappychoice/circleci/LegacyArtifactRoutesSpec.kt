package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Artifact
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyArtifactRoutesSpec : Spek({
  val artifacts = (1..3).map { index ->
    Artifact(
      nodeIndex = 0,
      path = "/tmp/path/to/something$index",
      prettyPath = "\$CIRCLE_ARTIFACTS/path/to/something$index",
      url = "https://example.com/path/to/something$index"
    )
  }

  fun assertArtifactRoute(path: String, getArtifacts: (CircleCIAPIClient) -> Observable<List<Artifact>>) {
    MockWebServer().use { server ->
      server.start()
      val fixture = checkNotNull(Artifact::class.java.getResource("/com/github/unhappychoice/circleci/json/artifacts.json"))
      server.enqueue(MockResponse(headers = headersOf("Content-Type", "application/json"), body = fixture.readText()))

      val client = CircleCIAPIClient("test-token", server.url("/api/").toString())
      getArtifacts(client).test().assertResult(artifacts)

      assertEquals(1, server.requestCount)
      val request = server.takeRequest()
      assertEquals("GET", request.method)
      assertEquals(path, request.target)
    }
  }

  fun checkMalformedArtifacts(endpoint: String, getArtifacts: (CircleCIAPIClient) -> Observable<List<Artifact>>) {
    test("$endpoint rejects an invalid second node index without emitting a partial list") {
      val first = """{"node_index":0,"path":"log","pretty_path":"log","url":"https://example.com/log"}"""
      val second = """{"node_index":"invalid","path":"report","pretty_path":"report","url":"https://example.com/report"}"""
      MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = "[$first,$second]"))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())

        getArtifacts(client).test().assertFailure(JsonSyntaxException::class.java)
      }
    }
  }

  checkMalformedArtifacts("V1 getArtifacts") { it.client().getArtifacts("owner", "repo", 42) }
  checkMalformedArtifacts("V1 getLatestArtifacts") { it.client().getLatestArtifacts("owner", "repo") }
  checkMalformedArtifacts("V1.1 getArtifacts") { it.client1_1().getArtifacts("github", "owner", "repo", 42) }
  checkMalformedArtifacts("V1.1 getLatestArtifacts") { it.client1_1().getLatestArtifacts("github", "owner", "repo") }

  test("V1 GET requests and decodes build artifacts") {
    assertArtifactRoute("/api/v1/project/example-org/example-project/42/artifacts") {
      it.client().getArtifacts("example-org", "example-project", 42)
    }
  }

  test("V1.1 GET includes the VCS type and decodes build artifacts") {
    assertArtifactRoute("/api/v1.1/project/bitbucket/example-org/example-project/42/artifacts") {
      it.client1_1().getArtifacts("bitbucket", "example-org", "example-project", 42)
    }
  }

  test("V1 GET decodes latest artifacts and omits absent filters") {
    assertArtifactRoute("/api/v1/project/example-org/example-project/latest/artifacts") {
      it.client().getLatestArtifacts("example-org", "example-project")
    }
  }

  test("V1 GET encodes the latest artifacts branch and omits the filter") {
    assertArtifactRoute("/api/v1/project/example-org/example-project/latest/artifacts?branch=fix%2Ba%26b") {
      it.client().getLatestArtifacts("example-org", "example-project", branch = "fix+a&b")
    }
  }

  test("V1 GET sends the latest artifacts filter without a branch") {
    assertArtifactRoute("/api/v1/project/example-org/example-project/latest/artifacts?filter=successful") {
      it.client().getLatestArtifacts("example-org", "example-project", filter = "successful")
    }
  }

  test("V1.1 GET encodes the latest artifacts branch and omits the filter") {
    assertArtifactRoute("/api/v1.1/project/bitbucket/example-org/example-project/latest/artifacts?branch=fix%2Ba%26b") {
      it.client1_1().getLatestArtifacts("bitbucket", "example-org", "example-project", branch = "fix+a&b")
    }
  }

  test("V1.1 GET sends the latest artifacts filter without a branch") {
    assertArtifactRoute("/api/v1.1/project/bitbucket/example-org/example-project/latest/artifacts?filter=successful") {
      it.client1_1().getLatestArtifacts("bitbucket", "example-org", "example-project", filter = "successful")
    }
  }

  test("V1.1 GET decodes latest artifacts and sends the branch and filter") {
    assertArtifactRoute("/api/v1.1/project/bitbucket/example-org/example-project/latest/artifacts?branch=main&filter=successful") {
      it.client1_1().getLatestArtifacts("bitbucket", "example-org", "example-project", branch = "main", filter = "successful")
    }
  }
})
