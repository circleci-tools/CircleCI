package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.SummaryMetrics
import com.github.unhappychoice.circleci.v2.response.SummaryTrends
import com.google.gson.JsonParser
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
            val summary = fetchSummary(expectedOrgId, expectedProjectId)

            assertEquals(expectedOrgId, summary.org_id)
            assertEquals(expectedProjectId, summary.project_id)
            assertEquals(expectedOrgId, summary.orgId)
            assertEquals(expectedProjectId, summary.projectId)
            assertEquals(expectedOrgId?.length, summary.orgId?.length)
            assertEquals(expectedProjectId?.length, summary.projectId?.length)
            val data = requireNotNull(summary.projectData)
            assertEquals(SummaryMetrics(12, 480, 97, 0.75f, 1.5f), data.metrics)
            assertEquals(SummaryTrends(0.25f, 0.5f, 0.125f, -0.25f, 0.75f), data.trends)
        }
    }

    listOf("project_data", "project_workflow_data", "project_workflow_branch_data", "all_branches", "all_workflows")
        .forEach { omitted ->
            test("preserves the other sections when $omitted is omitted") {
                val summary = fetchSummary(orgId, projectId, omitted)
                fun expectedSize(section: String) = if (section == omitted) null else 0

                assertEquals(if (omitted == "project_data") null else 12L, summary.projectData?.metrics?.totalRuns)
                assertEquals(expectedSize("project_workflow_data"), summary.projectWorkflowData?.size)
                assertEquals(expectedSize("project_workflow_branch_data"), summary.projectWorkflowBranchData?.size)
                assertEquals(expectedSize("all_branches"), summary.allBranches?.size)
                assertEquals(expectedSize("all_workflows"), summary.allWorkflows?.size)
                assertEquals(summary.project_data, summary.projectData)
                assertEquals(summary.project_workflow_data, summary.projectWorkflowData)
                assertEquals(summary.project_workflow_branch_data, summary.projectWorkflowBranchData)
                assertEquals(summary.all_branches, summary.allBranches)
                assertEquals(summary.all_workflows, summary.allWorkflows)
            }
        }
})

private fun fetchSummary(orgId: String?, projectId: String?, omitted: String? = null) =
    MockWebServer().use { server ->
        server.start()
        val body = JsonParser.parseString("""
        {
          "org_id": ${orgId?.let { "\"$it\"" }},
          "project_id": ${projectId?.let { "\"$it\"" }},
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
        """.trimIndent()).asJsonObject
        omitted?.let { body.remove(it) }
        server.enqueue(MockResponse(body = body.toString()))

        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
        client.getProjectWorkflowsPageData("gh/example/project").blockingSingle()
    }
