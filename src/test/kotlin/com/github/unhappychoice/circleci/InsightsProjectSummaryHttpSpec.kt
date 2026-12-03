package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.SummaryMetrics
import com.github.unhappychoice.circleci.v2.response.SummaryTrends
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object InsightsProjectSummaryHttpSpec : Spek({
    val orgId = "497f6eca-6276-4993-bfeb-53cbbbba6f08"
    val projectId = "443e4567-e89b-12d3-a456-426614174000"

    listOf(null to null, orgId to projectId).forEach { (expectedOrgId, expectedProjectId) ->
        val identifierState = if (expectedOrgId == null) "null" else "populated"
        test("preserves $identifierState project summary identifiers and aggregate metrics") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(
                    MockResponse(
                        body = """
                            {
                              "org_id": ${expectedOrgId?.let { "\"$it\"" }},
                              "project_id": ${expectedProjectId?.let { "\"$it\"" }},
                              "project_data": {
                                "metrics": {
                                  "total_runs": 12,
                                  "total_duration_secs": 480,
                                  "total_credits_used": 97,
                                  "success_rate": 0.75,
                                  "throughput": 1.5
                                },
                                "trends": {
                                  "total_runs": 0.25,
                                  "total_duration_secs": 0.5,
                                  "total_credits_used": 0.125,
                                  "success_rate": -0.25,
                                  "throughput": 0.75
                                }
                              },
                              "project_workflow_data": [],
                              "project_workflow_branch_data": [],
                              "all_branches": [],
                              "all_workflows": []
                            }
                        """.trimIndent()
                    )
                )

                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                val summary = client.getProjectWorkflowsPageData("gh/example/project").blockingSingle()

                assertEquals(expectedOrgId, summary.org_id)
                assertEquals(expectedProjectId, summary.project_id)
                assertEquals(expectedOrgId, summary.orgId)
                assertEquals(expectedProjectId, summary.projectId)
                assertEquals(expectedOrgId?.length, summary.orgId?.length)
                assertEquals(expectedProjectId?.length, summary.projectId?.length)
                assertEquals(SummaryMetrics(12, 480, 97, 0.75f, 1.5f), summary.projectData.metrics)
                assertEquals(SummaryTrends(0.25f, 0.5f, 0.125f, -0.25f, 0.75f), summary.projectData.trends)
            }
        }
    }
})
