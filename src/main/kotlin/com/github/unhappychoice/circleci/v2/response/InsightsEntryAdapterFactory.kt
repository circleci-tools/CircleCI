package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class InsightsEntryAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val validate: (JsonObject) -> Unit = when (type.rawType) {
            WorkflowMetricsResponse.WorkflowMetric::class.java -> { item -> item.requireMetrics() }
            JobMetricsResponse.JobMetric::class.java -> { item -> item.requireMetrics().requireNumber("total_credits_used") }
            WorkflowRunsResponse.WorkflowRunItem::class.java -> { item ->
                item.requireString("id")
                item.requireString("created_at")
                item.requireNumber("credits_used")
            }
            else -> return null
        }
        val delegate = gson.getDelegateAdapter(this, type)
        val json = gson.getAdapter(JsonElement::class.java)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val item = json.read(reader) as? JsonObject ?: throw JsonSyntaxException("Expected an Insights entry")
                validate(item)
                return delegate.fromJsonTree(item)
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}

private fun JsonObject.requireMetrics(): JsonObject {
    requireString("name")
    val metrics = get("metrics") as? JsonObject ?: throw JsonSyntaxException("Expected a metrics object")
    metrics.requireNumber("total_runs")
    metrics.requireNumber("successful_runs")
    metrics.requireNumber("failed_runs")
    metrics.requireNumber("success_rate")
    metrics.requireNumber("throughput")
    if (metrics.get("duration_metrics") !is JsonObject) throw JsonSyntaxException("Expected a duration_metrics object")
    return metrics
}

private fun JsonObject.requireNumber(field: String) {
    if ((get(field) as? JsonPrimitive)?.isNumber != true) throw JsonSyntaxException("Expected a numeric $field")
}

private fun JsonObject.requireString(field: String) {
    if ((get(field) as? JsonPrimitive)?.isString != true) throw JsonSyntaxException("Expected a string $field")
}
