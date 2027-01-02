package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import java.lang.reflect.Type

internal class WorkflowSummaryDeserializer : JsonDeserializer<WorkflowSummary> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): WorkflowSummary {
        val summary = json as? JsonObject ?: throw JsonSyntaxException("Expected a workflow summary object")
        return WorkflowSummary(
            metrics = summary.section("metrics").metrics(),
            trends = summary.section("trends").trends(),
            workflowNames = context.deserialize<Array<String>?>(summary.get("workflow_names"), Array<String>::class.java)?.toList()
        )
    }

    private fun JsonObject.metrics() = WorkflowSummary.Metrics(
        totalRuns = long("total_runs"),
        failedRuns = long("failed_runs"),
        successfulRuns = long("successful_runs"),
        successRate = float("success_rate"),
        throughput = float("throughput"),
        mttr = nullableLong("mttr"),
        durationMetrics = section("duration_metrics").durations(),
        totalCreditsUsed = nullableLong("total_credits_used"),
        completedRuns = nullableLong("completed_runs"),
        windowStart = string("window_start"),
        windowEnd = string("window_end")
    )

    private fun JsonObject.durations() = DurationMetrics(
        min = nullableLong("min"),
        mean = nullableLong("mean"),
        median = nullableLong("median"),
        p95 = nullableLong("p95"),
        max = nullableLong("max"),
        standardDeviation = if (get("standard_deviation")?.isJsonNull == true) null else float("standard_deviation")
    )

    private fun JsonObject.trends() = WorkflowSummary.Trends(
        totalRuns = float("total_runs"),
        failedRuns = float("failed_runs"),
        successfulRuns = optionalFloat("successful_runs"),
        successRate = float("success_rate"),
        throughput = float("throughput"),
        mttr = float("mttr"),
        totalCreditsUsed = float("total_credits_used"),
        p95DurationSecs = optionalFloat("p95_duration_secs"),
        medianDurationSecs = optionalFloat("median_duration_secs")
    )

    private fun JsonObject.section(key: String) = get(key) as? JsonObject
        ?: throw JsonSyntaxException("Expected a workflow summary object for $key")

    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.asString
        ?: throw JsonSyntaxException("Expected a workflow summary string for $key")

    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isNumber }
        ?: throw JsonSyntaxException("Expected a workflow summary number for $key")

    private fun JsonObject.long(key: String) = try {
        number(key).asBigDecimal.longValueExact()
    } catch (error: ArithmeticException) {
        throw JsonSyntaxException("Expected a workflow summary integer for $key", error)
    }

    private fun JsonObject.nullableLong(key: String) = if (get(key)?.isJsonNull == true) null else long(key)

    private fun JsonObject.float(key: String) = number(key).asFloat.takeIf { it.isFinite() }
        ?: throw JsonSyntaxException("Expected a finite workflow summary number for $key")

    private fun JsonObject.optionalFloat(key: String) = if (get(key)?.isJsonNull == false) float(key) else null
}
