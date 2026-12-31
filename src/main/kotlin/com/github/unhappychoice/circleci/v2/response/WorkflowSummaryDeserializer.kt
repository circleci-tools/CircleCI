package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import java.lang.reflect.Type

internal class WorkflowSummaryDeserializer : JsonDeserializer<WorkflowSummary> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): WorkflowSummary {
        val summary = json.objectValue("workflow summary")
        return WorkflowSummary(
            metrics = summary.section("metrics").metrics(),
            trends = summary.section("trends").trends(),
            workflowNames = context.deserialize<Array<String>?>(summary.get("workflow_names"), Array<String>::class.java)?.toList()
        )
    }

    private fun JsonObject.metrics() = WorkflowSummary.Metrics(
        totalRuns = count("total_runs"),
        failedRuns = count("failed_runs"),
        successfulRuns = count("successful_runs"),
        successRate = measurement("success_rate"),
        throughput = measurement("throughput"),
        mttr = nullableCount("mttr"),
        durationMetrics = section("duration_metrics").durations(),
        totalCreditsUsed = nullableCount("total_credits_used"),
        completedRuns = nullableCount("completed_runs"),
        windowStart = timestamp("window_start"),
        windowEnd = timestamp("window_end")
    )

    private fun JsonObject.durations() = DurationMetrics(
        min = nullableCount("min"),
        mean = nullableCount("mean"),
        median = nullableCount("median"),
        p95 = nullableCount("p95"),
        max = nullableCount("max"),
        standardDeviation = if (required("standard_deviation").isJsonNull) null else measurement("standard_deviation")
    )

    private fun JsonObject.trends() = WorkflowSummary.Trends(
        totalRuns = measurement("total_runs"),
        failedRuns = measurement("failed_runs"),
        successfulRuns = optionalTrend("successful_runs"),
        successRate = measurement("success_rate"),
        throughput = measurement("throughput"),
        mttr = measurement("mttr"),
        totalCreditsUsed = measurement("total_credits_used"),
        p95DurationSecs = optionalTrend("p95_duration_secs"),
        medianDurationSecs = optionalTrend("median_duration_secs")
    )

    private fun JsonObject.section(name: String) = required(name).objectValue(name)

    private fun JsonElement.objectValue(name: String): JsonObject =
        if (isJsonObject) asJsonObject else throw invalidField(name)

    private fun JsonObject.timestamp(name: String): String {
        val value = required(name)
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) throw invalidField(name)
        return value.asString
    }

    private fun JsonObject.nullableCount(name: String) = if (required(name).isJsonNull) null else count(name)

    private fun JsonObject.count(name: String): Long = try {
        number(name).asBigDecimal.longValueExact().takeIf { it >= 0 } ?: throw invalidField(name)
    } catch (_: ArithmeticException) {
        throw invalidField(name)
    } catch (_: NumberFormatException) {
        throw invalidField(name)
    }

    private fun JsonObject.optionalTrend(name: String) =
        if (!has(name) || get(name).isJsonNull) null else measurement(name)

    private fun JsonObject.measurement(name: String) = number(name).asFloat.takeIf { it.isFinite() } ?: throw invalidField(name)

    private fun JsonObject.number(name: String) =
        required(name).takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber } ?: throw invalidField(name)

    private fun JsonObject.required(name: String): JsonElement = get(name) ?: throw invalidField(name)

    private fun invalidField(name: String) = JsonParseException("Invalid or missing workflow summary field: $name")
}
