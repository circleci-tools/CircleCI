package com.github.unhappychoice.circleci

import com.google.gson.JsonNull
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object WorkflowSummaryValidationSpec : Spek({
    fun assertRejected(body: String) {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = body))
            client.getWorkflowSummary("gh/example/project", "ci").test()
                .assertFailure(JsonParseException::class.java)
        }
    }

    val requiredFields = listOf(
        "metrics", "trends", "metrics.duration_metrics",
        "metrics.total_runs", "metrics.successful_runs", "metrics.failed_runs",
        "metrics.success_rate", "metrics.throughput", "metrics.window_start", "metrics.window_end",
        "trends.total_runs", "trends.failed_runs", "trends.success_rate",
        "trends.throughput", "trends.mttr", "trends.total_credits_used"
    )
    val nullableFields = listOf("metrics.mttr", "metrics.total_credits_used", "metrics.completed_runs") +
        listOf("min", "mean", "median", "p95", "max", "standard_deviation").map { "metrics.duration_metrics.$it" }

    (requiredFields + nullableFields).forEach { path ->
        test("rejects missing $path") {
            val summary = workflowSummaryFixture()
            val keys = path.split('.')
            keys.dropLast(1).fold(summary) { parent, key -> parent.getAsJsonObject(key) }.remove(keys.last())
            assertRejected(summary.toString())
        }
    }

    requiredFields.forEach { path ->
        test("rejects null $path") {
            val summary = workflowSummaryFixture()
            val keys = path.split('.')
            keys.dropLast(1).fold(summary) { parent, key -> parent.getAsJsonObject(key) }.add(keys.last(), JsonNull.INSTANCE)
            assertRejected(summary.toString())
        }
    }

    listOf("-1", "0.5", "9223372036854775808", "1e2147483648", "\"0\"", "false").forEach { value ->
        test("rejects invalid total_runs of $value") {
            val summary = workflowSummaryFixture()
            summary.getAsJsonObject("metrics").add("total_runs", JsonParser.parseString(value))
            assertRejected(summary.toString())
        }
    }

    test("rejects a numeric window start") {
        val summary = workflowSummaryFixture()
        summary.getAsJsonObject("metrics").addProperty("window_start", 0)
        assertRejected(summary.toString())
    }

    test("rejects a trend outside the finite float range") {
        val summary = workflowSummaryFixture()
        summary.getAsJsonObject("trends").addProperty("throughput", 1e50)
        assertRejected(summary.toString())
    }

    test("keeps zero counts and accepts absent and null optional trends") {
        val body = workflowSummaryFixture()
        body.remove("workflow_names")
        body.getAsJsonObject("metrics").addProperty("total_runs", 0)
        body.getAsJsonObject("metrics").add("completed_runs", JsonNull.INSTANCE)
        body.getAsJsonObject("trends").apply {
            add("successful_runs", JsonNull.INSTANCE)
            remove("median_duration_secs")
            add("p95_duration_secs", JsonNull.INSTANCE)
        }
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = body.toString()))
            val summary = client.getWorkflowSummary("gh/example/project", "ci").blockingSingle()
            assertNull(summary.workflowNames)
            assertEquals(0L, summary.metrics.totalRuns)
            assertNull(summary.metrics.completedRuns)
            assertEquals(0f, summary.trends.failedRuns)
            assertNull(summary.trends.successfulRuns)
            assertNull(summary.trends.medianDurationSecs)
            assertNull(summary.trends.p95DurationSecs)
        }
    }
})
