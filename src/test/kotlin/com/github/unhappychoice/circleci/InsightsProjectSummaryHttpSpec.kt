package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ProjectWorkflowsPageData
import com.github.unhappychoice.circleci.v2.response.SummaryMetrics
import com.github.unhappychoice.circleci.v2.response.SummaryTrends
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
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
                val summary = fetchSummary(orgId, projectId) { remove(omitted) }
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

    test("preserves zero metrics and trends in populated sections") {
        val summary = fetchSummary(orgId, projectId) {
            addWorkflows()
            getAsJsonObject("project_data").getAsJsonObject("metrics").addProperty("total_runs", 0)
        }

        assertEquals(0L, summary.projectData?.metrics?.totalRuns)
        val workflow = requireNotNull(summary.projectWorkflowData).single()
        assertEquals("build", workflow.workflowName)
        assertEquals(0L, workflow.metrics.totalCreditsUsed)
        val branch = requireNotNull(summary.projectWorkflowBranchData).single()
        assertEquals("main", branch.branch)
        assertEquals(0f, branch.trends.p95DurationSecs)
    }

    test("round-trips populated project, workflow and branch sections through Gson") {
        val summary = fetchSummary(orgId, projectId) { addWorkflows() }
        val gson = Gson()

        assertEquals(summary, gson.fromJson(gson.toJson(summary), ProjectWorkflowsPageData::class.java))
    }

    listOf(
        "project_workflow_data[0].workflow_name" to "42",
        "project_workflow_branch_data[0].branch" to "false",
        "project_data.trends.throughput" to "\"1.5\"",
        "project_data.metrics.total_runs" to "1e9999999999",
        "project_data.metrics.total_runs" to "0.5",
        "project_data.metrics.total_duration_secs" to "9223372036854775808",
        "project_data.metrics.total_credits_used" to "-9223372036854775809",
        "project_workflow_data[0].metrics.total_runs" to "1.00000000000000001",
        "project_workflow_branch_data[0].metrics.total_credits_used" to "1e20"
    ).forEach { (path, value) ->
        test("rejects $value at $path") {
            val error = assertThrows(JsonParseException::class.java) {
                fetchSummary(orgId, projectId) {
                    addWorkflows()
                    parentOf(path).add(path.substringAfterLast('.'), JsonParser.parseString(value))
                }
            }
            assertTrue(error.message.orEmpty().contains(path), error.message)
        }
    }

    test("preserves Long boundaries and fractional workflow trends") {
        val summary = fetchSummary(orgId, projectId) {
            addWorkflows()
            parentOf("project_data.metrics.total_runs").apply {
                addProperty("total_runs", Long.MAX_VALUE)
                addProperty("total_duration_secs", Long.MIN_VALUE)
            }
            parentOf("project_workflow_data[0].trends.total_runs").addProperty("total_runs", 0.5)
        }

        assertEquals(Long.MAX_VALUE, summary.projectData?.metrics?.totalRuns)
        assertEquals(Long.MIN_VALUE, summary.projectData?.metrics?.totalDurationSecs)
        assertEquals(0.5f, summary.projectWorkflowData?.single()?.trends?.totalRuns)
    }

    listOf("project_workflow_data", "project_workflow_branch_data").forEach { section ->
        test("rejects a null entry in $section") {
            val error = assertThrows(JsonParseException::class.java) {
                fetchSummary(orgId, projectId) {
                    addWorkflows()
                    getAsJsonArray(section).add(JsonNull.INSTANCE)
                }
            }
            assertTrue(error.message.orEmpty().contains("$section[1]"), error.message)
        }
    }

    listOf(
        "project_data.metrics",
        "project_data.trends",
        "project_data.metrics.total_runs",
        "project_data.trends.throughput",
        "project_workflow_data[0].workflow_name",
        "project_workflow_data[0].metrics",
        "project_workflow_data[0].trends.success_rate",
        "project_workflow_branch_data[0].workflow_name",
        "project_workflow_branch_data[0].branch",
        "project_workflow_branch_data[0].metrics.p95_duration_secs",
        "project_workflow_branch_data[0].trends"
    ).forEach { path ->
        listOf("missing", "null").forEach { state ->
            test("rejects $state $path") {
                val error = assertThrows(JsonParseException::class.java) {
                    fetchSummary(orgId, projectId) {
                        addWorkflows()
                        val parent = parentOf(path)
                        val field = path.substringAfterLast('.')
                        if (state == "missing") parent.remove(field) else parent.add(field, JsonNull.INSTANCE)
                    }
                }
                assertTrue(error.message.orEmpty().contains(path), error.message)
            }
        }
    }
})

private fun JsonObject.parentOf(path: String): JsonObject =
    path.substringBeforeLast('.').split('.').fold(this) { parent, key ->
        if (key.endsWith("[0]")) parent.getAsJsonArray(key.removeSuffix("[0]"))[0].asJsonObject
        else parent.getAsJsonObject(key)
    }

private fun JsonObject.addWorkflows() {
    val values = JsonParser.parseString("""
        {"total_runs": 0, "total_credits_used": 0, "success_rate": 0, "p95_duration_secs": 0}
    """.trimIndent())
    val workflow = JsonObject().apply {
        addProperty("workflow_name", "build")
        add("metrics", values)
        add("trends", values.deepCopy())
    }
    getAsJsonArray("project_workflow_data").add(workflow)
    getAsJsonArray("project_workflow_branch_data").add(workflow.deepCopy().apply { addProperty("branch", "main") })
}

private fun fetchSummary(orgId: String?, projectId: String?, customize: JsonObject.() -> Unit = {}) =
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
        body.customize()
        server.enqueue(MockResponse(body = body.toString()))

        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
        client.getProjectWorkflowsPageData("gh/example/project").blockingSingle()
    }
