package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object InsightsBranchFilterSpec : Spek({
    val project = "gh/example/project"

    fun CircleCIAPIClientV2.requests(allBranches: Boolean?, branch: String?): List<Pair<Observable<*>, String>> = listOf(
        getProjectWorkflowMetrics(project, allBranches = allBranches, branch = branch) to "{}",
        getProjectWorkflowRuns(project, "ci", allBranches = allBranches, branch = branch) to "{}",
        getProjectWorkflowJobMetrics(project, "ci", allBranches = allBranches, branch = branch) to "{}",
        getProjectWorkflowJobMetrics(project, "ci", allBranches = allBranches, branch = branch, jobName = "lint") to "{}",
        getWorkflowSummary(project, "ci", allBranches, branch) to workflowSummaryFixture().toString(),
        getProjectWorkflowTestMetrics(project, "ci", allBranches, branch) to "{}"
    )

    listOf(true, false).forEach { allBranches ->
        test("rejects all-branches=$allBranches with a branch before sending any Insights request") {
            MockWebServer().use { server ->
                server.start()
                val baseUrl = server.url("/api/").toString()
                val clients = listOf(CircleCIAPIClient("token", baseUrl), CircleCIAPIClient.async("token", baseUrl))
                clients.forEach { client ->
                    client.clientV2().requests(allBranches, "main").forEach { (request, body) ->
                        server.enqueue(MockResponse(body = body))
                        request.test().awaitDone(5, SECONDS).assertFailure(IllegalArgumentException::class.java)
                    }
                }
                assertEquals(0, server.requestCount)
            }
        }
    }

    listOf(null to null, null to "release/v1", true to null, false to null).forEach { (allBranches, branch) ->
        test("encodes Insights filters for all-branches=$allBranches and branch=$branch") {
            MockWebServer().use { server ->
                server.start()
                val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
                client.requests(allBranches, branch).forEach { (request, body) ->
                    server.enqueue(MockResponse(body = body))
                    request.blockingSingle()
                    val url = server.takeRequest().url
                    assertEquals(listOfNotNull(allBranches?.toString()), url.queryParameterValues("all-branches"))
                    assertEquals(listOfNotNull(branch), url.queryParameterValues("branch"))
                }
            }
        }
    }
})
