package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.JobMetricsResponse
import com.github.unhappychoice.circleci.v2.response.WorkflowMetricsResponse
import com.github.unhappychoice.circleci.v2.response.WorkflowRunsResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object InsightsPageHttpSpec : Spek({
    val project = "gh/example/project"

    fun withPages(body: String, check: (CircleCIAPIClientV2) -> Unit) {
        MockWebServer().use { server ->
            server.start()
            repeat(3) { server.enqueue(MockResponse(body = body)) }
            check(CircleCIAPIClient("token", server.url("/api/").toString()).clientV2())
        }
    }

    listOf("null", "{}", """{"items":null}""", """{"items":[null]}""").forEach { body ->
        test("rejects Insights pages with invalid items in $body") {
            withPages(body) { client ->
                client.getProjectWorkflowMetrics(project).test().assertFailure(JsonSyntaxException::class.java)
                client.getProjectWorkflowRuns(project, "ci").test().assertFailure(JsonSyntaxException::class.java)
                client.getProjectWorkflowJobMetrics(project, "ci").test().assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    test("serializes empty Insights pages with their continuation token") {
        val gson = Gson()
        val expected = JsonParser.parseString("""{"items":[],"next_page_token":"next"}""")
        listOf(
            WorkflowMetricsResponse(emptyList(), "next"),
            WorkflowRunsResponse(emptyList(), "next"),
            JobMetricsResponse(emptyList(), "next")
        ).forEach { page ->
            assertEquals(expected, gson.toJsonTree(page))
        }
    }

    test("preserves the continuation token on empty Insights pages") {
        withPages("""{"items":[],"next_page_token":"next"}""") { client ->
            client.getProjectWorkflowMetrics(project).test().assertResult(WorkflowMetricsResponse(emptyList(), "next"))
            client.getProjectWorkflowRuns(project, "ci").test().assertResult(WorkflowRunsResponse(emptyList(), "next"))
            client.getProjectWorkflowJobMetrics(project, "ci").test().assertResult(JobMetricsResponse(emptyList(), "next"))
        }
    }
})
