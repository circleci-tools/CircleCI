package com.github.unhappychoice.circleci

import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object JobResultPageHttpSpec : Spek({
    val slug = "gh/example/project"
    val jobNumber = "123"

    mapOf(
        "[]" to "job result page object",
        "{}" to "items",
        """{"items":null}""" to "items",
        """{"items":{}}""" to "items",
        """{"items":[{},null]}""" to "items[1]",
        """{"items":[],"next_page_token":false}""" to "next_page_token",
        """{"items":[],"next_page_token":123}""" to "next_page_token",
        """{"items":[],"next_page_token":{}}""" to "next_page_token",
        """{"items":[],"next_page_token":[]}""" to "next_page_token"
    ).forEach { (body, field) ->
        test("rejects $body before returning or streaming job results") {
            MockWebServer().use { server ->
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                val calls = listOf(
                    client.getWorkflowJobs("workflow-id"),
                    client.getTests(slug, jobNumber),
                    client.getJobArtifacts(slug, jobNumber),
                    client.workflowJobs("workflow-id").toObservable(),
                    client.jobTests(slug, jobNumber).toObservable(),
                    client.jobArtifacts(slug, jobNumber).toObservable()
                )
                calls.forEach { server.enqueue(MockResponse(body = body)) }
                server.enqueue(MockResponse(code = 503))

                calls.forEachIndexed { index, call ->
                    call.test().awaitDone(5, SECONDS)
                        .assertFailure(JsonSyntaxException::class.java)
                        .assertError { it.message.orEmpty().contains(field) }
                    assertEquals(index + 1, server.requestCount)
                }
            }
        }
    }

    test("completes on an empty page without a continuation token") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"items":[]}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.workflowJobs("workflow-id").test().awaitDone(5, SECONDS).assertResult()
            assertEquals(1, server.requestCount)
        }
    }
})
