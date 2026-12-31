package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.DurationMetrics
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object WorkflowSummaryResponseSpec : Spek({
    listOf(Triple(null, 0L, null), Triple(0L, null, 0.0f)).forEach { (firstMetric, secondMetric, successfulRunsTrend) ->
        test("decodes workflow summary fields with mttr $firstMetric and credits $secondMetric") {
            val standardDeviation = secondMetric?.toFloat()
            val windowStart = "2025-01-01T00:00:00Z"
            val windowEnd = "2025-01-03T00:00:00Z"

            val summary = decodeSummary(workflowSummaryBody(firstMetric, secondMetric, successfulRunsTrend))
                .assertComplete().assertNoErrors().values().single()

            assertEquals(firstMetric, summary.metrics.mttr)
            assertEquals(secondMetric, summary.metrics.totalCreditsUsed)
            assertEquals(
                DurationMetrics(
                    firstMetric, secondMetric, firstMetric, secondMetric, firstMetric, standardDeviation
                ),
                summary.metrics.durationMetrics
            )
            assertEquals(4L, summary.metrics.completedRuns)
            assertEquals(windowStart, summary.metrics.windowStart)
            assertEquals(windowEnd, summary.metrics.windowEnd)
            assertEquals(successfulRunsTrend, summary.trends.successfulRuns)
            assertEquals(0.25f, summary.trends.p95DurationSecs)
            assertEquals(-0.5f, summary.trends.medianDurationSecs)
            assertEquals(listOf("build", "deploy"), summary.workflowNames)
        }
    }

    val required = listOf(
        "metrics", "trends", "metrics.duration_metrics",
        "metrics.total_runs", "metrics.successful_runs", "metrics.failed_runs",
        "metrics.success_rate", "metrics.throughput", "metrics.window_start", "metrics.window_end",
        "trends.total_runs", "trends.failed_runs", "trends.success_rate", "trends.throughput",
        "trends.mttr", "trends.total_credits_used"
    )
    val nullable = listOf("metrics.mttr", "metrics.total_credits_used", "metrics.completed_runs") +
        listOf("min", "mean", "median", "p95", "max", "standard_deviation").map { "metrics.duration_metrics.$it" }

    (required + nullable).forEach { path ->
        test("rejects an incomplete workflow summary at $path without emitting a value") {
            val body = JsonParser.parseString(workflowSummaryBody()).asJsonObject
            val keys = path.split('.')
            val parent = keys.dropLast(1).fold(body) { entry, key -> entry.getAsJsonObject(key) }
            parent.remove(keys.last())
            assertRejected(body.toString())
            if (path in required) {
                parent.add(keys.last(), JsonNull.INSTANCE)
                assertRejected(body.toString())
            }
        }
    }

    test("accepts an explicit null for completed runs") {
        val body = JsonParser.parseString(workflowSummaryBody()).asJsonObject
        body.getAsJsonObject("metrics").add("completed_runs", JsonNull.INSTANCE)
        val summary = decodeSummary(body.toString()).assertComplete().assertNoErrors().values().single()
        assertEquals(null, summary.metrics.completedRuns)
    }

    test("rejects invalid summary objects and measurements") {
        assertRejected("[]")
        assertRejected("{}")
        assertRejected("null")
        assertRejected(workflowSummaryBody().replace("\"total_runs\": 5", "\"total_runs\": 0.5"))
        assertRejected(workflowSummaryBody().replace("\"throughput\": 2.5", "\"throughput\": 1e50"))
    }

    listOf("window_start" to JsonPrimitive(0), "total_runs" to JsonPrimitive("5")).forEach { (key, value) ->
        test("rejects a workflow summary with the wrong JSON type for metrics.$key") {
            val body = JsonParser.parseString(workflowSummaryBody()).asJsonObject
            body.getAsJsonObject("metrics").add(key, value)
            assertRejected(body.toString())
        }
    }

    test("accepts a summary without workflow names") {
        val body = JsonParser.parseString(workflowSummaryBody()).asJsonObject
        body.remove("workflow_names")
        val summary = decodeSummary(body.toString()).assertComplete().assertNoErrors().values().single()
        assertEquals(null, summary.workflowNames)
    }

    test("preserves zero counters and nullable trends") {
        val body = JsonParser.parseString(workflowSummaryBody()).asJsonObject
        val metrics = body.getAsJsonObject("metrics")
        listOf("total_runs", "successful_runs", "completed_runs").forEach { metrics.addProperty(it, 0) }
        val trends = body.getAsJsonObject("trends")
        trends.add("successful_runs", JsonNull.INSTANCE)
        trends.add("p95_duration_secs", JsonNull.INSTANCE)
        trends.remove("median_duration_secs")
        val summary = decodeSummary(body.toString()).assertComplete().assertNoErrors().values().single()
        assertEquals(0L, summary.metrics.totalRuns)
        assertEquals(0L, summary.metrics.failedRuns)
        assertEquals(0f, summary.trends.successRate)
        assertEquals(null, summary.trends.successfulRuns)
        assertEquals(null, summary.trends.p95DurationSecs)
        assertEquals(null, summary.trends.medianDurationSecs)
    }
})

private fun assertRejected(body: String) {
    decodeSummary(body).assertFailure(JsonSyntaxException::class.java)
}

private fun decodeSummary(body: String) = MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = body))
    val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
    client.getWorkflowSummary("gh/example/project", "build").test()
}
