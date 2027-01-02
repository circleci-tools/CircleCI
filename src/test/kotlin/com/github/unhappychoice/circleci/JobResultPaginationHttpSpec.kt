package com.github.unhappychoice.circleci

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

object JobResultPaginationHttpSpec : Spek({
    val slug = "gh/example/project"
    val jobNumber = "123"
    val jobPath = "/api/v2/project/gh%2Fexample%2Fproject/123"

    test("streams workflow jobs through empty pages and restarts for each subscription") {
        MockWebServer().use { server ->
            server.start()
            val jobs = server.client().workflowJobs("workflow-id", maxPages = 3).map { it.name }
            assertEquals(0, server.requestCount)

            repeat(2) {
                server.enqueue(page(workflowJobJson("build"), "page + token"))
                server.enqueue(page("", "last"))
                server.enqueue(page(workflowJobJson("test")))
                jobs.test().awaitDone(5, SECONDS).assertResult("build", "test")

                val path = "/api/v2/workflow/workflow-id/job"
                assertEquals(path, server.takeRequest(1, SECONDS)?.target)
                assertEquals("$path?page-token=page%20%2B%20token", server.takeRequest(1, SECONDS)?.target)
                assertEquals("$path?page-token=last", server.takeRequest(1, SECONDS)?.target)
            }
            assertEquals(6, server.requestCount)
        }
    }

    test("bounds requests for one item when empty pages return fresh continuation tokens") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page("", "first"))
            server.enqueue(page("", "second"))
            server.enqueue(page("", "third"))

            server.client().workflowJobs("workflow-id", maxPages = 2)
                .test(1).awaitDone(5, SECONDS)
                .assertFailure(IllegalStateException::class.java)
                .assertError { it.message == "Job result pagination exceeded the page budget of 2" }

            assertEquals(2, server.requestCount)
        }
    }

    test("signals an exhausted page budget after delivering the last requested item") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page(listOf("build", "test").joinToString { workflowJobJson(it) }, "next"))
            server.enqueue(MockResponse(code = 503))

            val subscriber = server.client().workflowJobs("workflow-id", maxPages = 1).map { it.name }.test(1)
            subscriber.awaitCount(1).assertValue("build").assertNotComplete().assertNoErrors()

            subscriber.requestMore(1).awaitDone(5, SECONDS)
                .assertFailure(IllegalStateException::class.java, "build", "test")
                .assertError { it.message == "Job result pagination exceeded the page budget of 1" }

            assertEquals(1, server.requestCount)
        }
    }

    test("rejects a non-positive page budget without fetching a page") {
        MockWebServer().use { server ->
            server.start()
            server.client().jobTests(slug, jobNumber, maxPages = 0)
                .test().awaitDone(5, SECONDS)
                .assertFailure(IllegalArgumentException::class.java)

            assertEquals(0, server.requestCount)
        }
    }

    listOf(listOf("again"), listOf("a", "b")).forEach { tokens ->
        val returnedTokens = tokens + tokens.first()
        test("rejects repeated continuation tokens (${returnedTokens.joinToString(" -> ")})") {
            MockWebServer().use { server ->
                server.start()
                tokens.forEach { server.enqueue(page("", it)) }
                server.enqueue(page(workflowJobJson("build"), tokens.first()))
                server.enqueue(MockResponse(code = 503))

                server.client().workflowJobs("workflow-id").map { it.name }
                    .test(1).awaitDone(5, SECONDS)
                    .assertFailure(IllegalStateException::class.java, "build")
                    .assertError { it.message == "Repeated continuation token during job result pagination" }

                val path = "/api/v2/workflow/workflow-id/job"
                assertEquals(path, server.takeRequest(1, SECONDS)?.target)
                tokens.forEach {
                    assertEquals("$path?page-token=$it", server.takeRequest(1, SECONDS)?.target)
                }
                assertEquals(returnedTokens.size, server.requestCount)
            }
        }
    }

    test("rejects a null artifact before emitting any item from the page") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page("""${artifact("valid.txt", 0)}, null"""))

            server.client().jobArtifacts(slug, jobNumber).test().awaitDone(5, SECONDS)
                .assertFailure(JsonParseException::class.java)
                .assertError { it.message == "Expected an artifact object" }
        }
    }

    listOf("url", "path", "node_index").forEach { field ->
        listOf("missing", "null").forEach { state ->
            test("rejects a $state artifact $field before emitting a page or item") {
                MockWebServer().use { server ->
                    server.start()
                    val item = JsonParser.parseString(artifact("junit.xml", 0)).asJsonObject
                    if (state == "missing") item.remove(field) else item.add(field, null)
                    repeat(2) { server.enqueue(page(item.toString())) }
                    val client = server.client()
                    val message = "Expected a non-null artifact field: $field"

                    client.getJobArtifacts(slug, jobNumber).test().awaitDone(5, SECONDS)
                        .assertFailure(JsonParseException::class.java).assertError { it.message == message }
                    client.jobArtifacts(slug, jobNumber).test().awaitDone(5, SECONDS)
                        .assertFailure(JsonParseException::class.java).assertError { it.message == message }
                }
            }
        }
    }

    test("stops requesting artifact pages when a matching item is found") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page(artifact("other.txt", 0), "next"))
            server.enqueue(page(artifact("junit.xml", 1), "unused"))

            server.client().jobArtifacts(slug, jobNumber)
                .map { it.path }.filter { it == "junit.xml" }.take(1)
                .test().awaitDone(5, SECONDS).assertResult("junit.xml")

            assertEquals("$jobPath/artifacts", server.takeRequest(1, SECONDS)?.target)
            assertEquals("$jobPath/artifacts?page-token=next", server.takeRequest(1, SECONDS)?.target)
            assertEquals(null, server.takeRequest(1, SECONDS))
        }
    }

    test("waits for the first item request and completes after the final item") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page(artifact("junit.xml", 1)))

            val subscriber = server.client().jobArtifacts(slug, jobNumber, maxPages = 1).map { it.path }.test(0)
            assertEquals(null, server.takeRequest(1, SECONDS))
            subscriber.assertEmpty()

            subscriber.requestMore(1).awaitDone(5, SECONDS).assertResult("junit.xml")
            assertEquals("$jobPath/artifacts", server.takeRequest(1, SECONDS)?.target)
            assertEquals(1, server.requestCount)
        }
    }

    test("rejects non-positive demand without fetching a page") {
        MockWebServer().use { server ->
            server.start()
            val subscriber = server.client().jobArtifacts(slug, jobNumber).test(0)

            subscriber.requestMore(-1).awaitDone(5, SECONDS)
                .assertFailure(IllegalArgumentException::class.java)
            assertEquals(0, server.requestCount)
        }
    }

    fun assertRejectedTest(entry: String) {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(page("${testEntry("first")}, $entry")) }
            val client = server.client()

            client.getTests(slug, jobNumber).test().assertFailure(JsonSyntaxException::class.java)
            client.jobTests(slug, jobNumber).test().awaitDone(5, SECONDS)
                .assertFailure(JsonSyntaxException::class.java)
        }
    }

    listOf("name", "result", "run_time", "source", "file", "classname").forEach { field ->
        listOf("missing", "null").forEach { problem ->
            test("rejects a $problem $field before emitting any tests from the page") {
                val entry = testEntry("second")
                if (problem == "missing") entry.remove(field) else entry.add(field, JsonNull.INSTANCE)
                assertRejectedTest(entry.toString())
            }
        }
    }

    test("rejects a non-object test entry before emitting any tests from the page") {
        assertRejectedTest("null")
    }

    test("rejects a quoted runtime before emitting any tests from the page") {
        assertRejectedTest(testEntry("second").apply { addProperty("run_time", "0") }.toString())
    }

    test("rejects a numeric name before emitting any tests from the page") {
        assertRejectedTest(testEntry("second").apply { addProperty("name", 123) }.toString())
    }

    test("streams explicit zero runtimes with null or omitted messages") {
        MockWebServer().use { server ->
            server.start()
            val entry = testEntry("first").apply { add("message", JsonNull.INSTANCE) }
            server.enqueue(page("$entry, ${testEntry("second")}"))

            server.client().jobTests(slug, jobNumber).map { it.runTime to it.message }
                .test().awaitDone(5, SECONDS).assertResult(0.0 to null, 0.0 to null)
        }
    }

    test("cancels at a page boundary without fetching the next page") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page(testEntry("first").toString(), "next"))
            server.enqueue(page("", "unused"))

            val subscriber = server.client().jobTests(slug, jobNumber).map { it.name }.test(1)
            assertEquals("$jobPath/tests", server.takeRequest(5, SECONDS)?.target)
            subscriber.awaitCount(1).assertValue("first").assertNotComplete().assertNoErrors()
            assertEquals(null, server.takeRequest(1, SECONDS))

            subscriber.cancel()
            assertEquals(null, server.takeRequest(1, SECONDS))
        }
    }

    test("waits at a page boundary and uses further demand across an empty page to an HTTP error") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(page("${testEntry("first")}, ${testEntry("second")}", "tests"))
            server.enqueue(page("", "error"))
            server.enqueue(MockResponse(code = 503))

            val results = server.client().jobTests(slug, jobNumber).map { it.name }
            val subscriber = results.test(1)
            assertEquals("$jobPath/tests", server.takeRequest(5, SECONDS)?.target)
            assertEquals(null, server.takeRequest(1, SECONDS))
            subscriber.assertValue("first").assertNotComplete().assertNoErrors()

            subscriber.requestMore(1).awaitCount(2)
                .assertValues("first", "second").assertNotComplete().assertNoErrors()
            assertEquals(null, server.takeRequest(1, SECONDS))

            subscriber.requestMore(1).awaitDone(5, SECONDS)
                .assertValues("first", "second")
                .assertError { it is HttpException && it.code() == 503 }
            assertEquals("$jobPath/tests?page-token=tests", server.takeRequest(1, SECONDS)?.target)
            assertEquals("$jobPath/tests?page-token=error", server.takeRequest(1, SECONDS)?.target)
        }
    }
})

private fun MockWebServer.client(): CircleCIAPIClientV2 =
    CircleCIAPIClient("test-token", url("/api/").toString()).clientV2()

private fun page(items: String, next: String? = null): MockResponse {
    val token = next?.let { "\"$it\"" }
    return MockResponse(body = """{"items":[$items],"next_page_token":$token}""")
}

private fun artifact(path: String, nodeIndex: Int) =
    """{"path":"$path","node_index":$nodeIndex,"url":"https://example.com/$path"}"""

private fun testEntry(name: String) = JsonObject().apply {
    addProperty("name", name)
    addProperty("result", "success")
    addProperty("run_time", 0.0)
    addProperty("source", "junit")
    addProperty("file", "ExampleTest.kt")
    addProperty("classname", "ExampleTest")
}
