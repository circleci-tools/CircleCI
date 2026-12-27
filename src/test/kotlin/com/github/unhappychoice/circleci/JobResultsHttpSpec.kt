package com.github.unhappychoice.circleci

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object JobResultsHttpSpec : Spek({
    val projectSlug = "gh/example/project"
    val jobNumber = "123"
    val jobPath = "/api/v2/project/gh%2Fexample%2Fproject/123"
    val token = "page + token"
    val encodedQuery = "page-token=page%20%2B%20token"

    test("fetches the next job artifacts page using the response token") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(
                body = """{"items":[{"path":"first.txt","node_index":0,"url":"https://example.com/first.txt"}],"next_page_token":"$token"}"""
            ))
            server.enqueue(MockResponse(
                body = """{"items":[{"path":"second.txt","node_index":1,"url":"https://example.com/second.txt"}],"next_page_token":null}"""
            ))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val path = "$jobPath/artifacts"

            val firstPage = client.getJobArtifacts(projectSlug, jobNumber).blockingSingle()
            assertEquals(path, server.takeRequest(1, SECONDS)?.target)
            assertEquals("first.txt", firstPage.items.single().path)
            assertEquals(0, firstPage.items.single().nodeIndex)
            assertEquals(token, firstPage.nextPageToken)

            val secondPage = client.getJobArtifacts(projectSlug, jobNumber, firstPage.nextPageToken).blockingSingle()
            assertEquals("$path?$encodedQuery", server.takeRequest(1, SECONDS)?.target)
            assertEquals("second.txt", secondPage.items.single().path)
            assertEquals(1, secondPage.items.single().nodeIndex)
            assertNull(secondPage.nextPageToken)
        }
    }

    test("fetches the next job tests page using the response token") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = testPage("firstTest", "\"$token\"", "success", "null")))
            server.enqueue(MockResponse(body = testPage("secondTest", "null", "failure", "\"Expected 1 but was 2\"")))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val path = "$jobPath/tests"

            val firstPage = client.getTests(projectSlug, jobNumber).blockingSingle()
            assertEquals(path, server.takeRequest(1, SECONDS)?.target)
            assertEquals("firstTest", firstPage.items.single().name)
            assertNull(firstPage.items.single().message)
            assertEquals(token, firstPage.nextPageToken)

            val secondPage = client.getTests(projectSlug, jobNumber, firstPage.nextPageToken).blockingSingle()
            assertEquals("$path?$encodedQuery", server.takeRequest(1, SECONDS)?.target)
            assertEquals("secondTest", secondPage.items.single().name)
            assertEquals("Expected 1 but was 2", secondPage.items.single().message)
            assertNull(secondPage.nextPageToken)
        }
    }
})

private fun testPage(name: String, tokenJson: String, result: String, messageJson: String) = """
    {
      "items": [{
        "name": "$name", "classname": "ExampleTest", "file": "ExampleTest.kt",
        "source": "junit", "run_time": 0.1, "result": "$result", "message": $messageJson
      }],
      "next_page_token": $tokenJson
    }
""".trimIndent()
