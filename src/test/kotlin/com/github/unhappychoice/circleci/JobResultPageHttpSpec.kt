package com.github.unhappychoice.circleci

import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object JobResultPageHttpSpec : Spek({
    val slug = "gh/example/project"
    val endpoints = listOf(
        Endpoint(
            "workflow jobs", workflowJobJson("build"),
            { getWorkflowJobs("workflow-id") }, { workflowJobs("workflow-id") }
        ),
        Endpoint(
            "job tests", testEntry("first").toString(),
            { getTests(slug, "123") }, { jobTests(slug, "123") }
        ),
        Endpoint(
            "job artifacts", """{"url":"https://example.com","path":"file","node_index":0}""",
            { getJobArtifacts(slug, "123") }, { jobArtifacts(slug, "123") }
        )
    )
    val invalidPages = listOf(
        "[]" to "job result page",
        "{}" to "items",
        """{"items":null}""" to "items",
        """{"items":{}}""" to "items",
        """{"items":[],"next_page_token":false}""" to "next_page_token",
        """{"items":[],"next_page_token":123}""" to "next_page_token",
        """{"items":[],"next_page_token":[]}""" to "next_page_token",
        """{"items":[],"next_page_token":{}}""" to "next_page_token"
    )

    endpoints.forEach { endpoint ->
        val nullItem = """{"items":[${endpoint.firstItem},null]}""" to "items[1]"
        (invalidPages + nullItem).forEach { (body, field) ->
            val description = if (field == "items[1]") "a null second item" else body
            test("${endpoint.name} rejects $description before emitting results or fetching another page") {
                MockWebServer().use { server ->
                    server.start()
                    val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                    repeat(2) { server.enqueue(MockResponse(body = body)) }
                    server.enqueue(MockResponse(code = 503))

                    endpoint.page(client).test().awaitDone(5, SECONDS)
                        .assertFailure(JsonSyntaxException::class.java)
                        .assertError { it.message?.contains(field) == true }
                    endpoint.stream(client).test().awaitDone(5, SECONDS)
                        .assertFailure(JsonSyntaxException::class.java)
                        .assertError { it.message?.contains(field) == true }
                    assertEquals(2, server.requestCount)
                }
            }
        }

        test("${endpoint.name} completes on an empty page without a continuation field") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """{"items":[]}"""))
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                endpoint.stream(client).test().awaitDone(5, SECONDS).assertResult()
                assertEquals(1, server.requestCount)
            }
        }
    }
})

private class Endpoint(
    val name: String,
    val firstItem: String,
    val page: CircleCIAPIClientV2.() -> Observable<*>,
    val stream: CircleCIAPIClientV2.() -> Flowable<*>
)
