package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.DurationMetrics
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object WorkflowSummaryResponseSpec : Spek({
    listOf(Triple(null, 0L, null), Triple(0L, null, 0.0f)).forEach { (firstMetric, secondMetric, successfulRunsTrend) ->
        test("decodes workflow summary fields with mttr $firstMetric and credits $secondMetric") {
            val standardDeviation = secondMetric?.toFloat()
            val windowStart = "2025-01-01T00:00:00Z"
            val windowEnd = "2025-01-03T00:00:00Z"

            MockWebServer().use { server ->
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                server.enqueue(MockResponse(
                    headers = headersOf("Content-Type", "application/json"),
                    body = workflowSummaryFixture(firstMetric, secondMetric, successfulRunsTrend).toString()
                ))

                val summary = client.getWorkflowSummary("gh/example/project", "build").blockingSingle()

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
    }
})
