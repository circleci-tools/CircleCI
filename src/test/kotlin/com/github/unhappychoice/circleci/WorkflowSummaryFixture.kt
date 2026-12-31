package com.github.unhappychoice.circleci

import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal fun workflowSummaryFixture(
    firstMetric: Long? = 0L,
    secondMetric: Long? = 0L,
    successfulRunsTrend: Float? = null
): JsonObject {
    val successfulRunsField = successfulRunsTrend?.let { "\"successful_runs\": $it," }.orEmpty()
    return JsonParser.parseString("""
        {
          "metrics": {
            "total_runs": 5,
            "successful_runs": 4,
            "failed_runs": 0,
            "success_rate": 1.0,
            "throughput": 2.5,
            "mttr": $firstMetric,
            "total_credits_used": $secondMetric,
            "completed_runs": 4,
            "window_start": "2025-01-01T00:00:00Z",
            "window_end": "2025-01-03T00:00:00Z",
            "duration_metrics": {
              "min": $firstMetric,
              "mean": $secondMetric,
              "median": $firstMetric,
              "p95": $secondMetric,
              "max": $firstMetric,
              "standard_deviation": ${secondMetric?.toFloat()}
            }
          },
          "trends": {
            $successfulRunsField
            "total_runs": 0.5,
            "failed_runs": 0.0,
            "success_rate": 0.0,
            "throughput": 0.5,
            "mttr": 0.0,
            "total_credits_used": 0.0,
            "p95_duration_secs": 0.25,
            "median_duration_secs": -0.5
          },
          "workflow_names": ["build", "deploy"]
        }
    """.trimIndent()).asJsonObject
}
