package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class TestMetricsAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (type.rawType != TestMetricsResponse::class.java) return null
        val delegate = gson.getDelegateAdapter(this, type)
        val json = gson.getAdapter(JsonElement::class.java)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val metrics = json.read(reader) as? JsonObject ?: throw JsonSyntaxException("Expected test metrics")
                metrics.validate()
                return delegate.fromJsonTree(metrics)
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun JsonObject.validate() {
        requireCounts("average_test_count", "most_failed_tests_extra", "slowest_tests_extra", "total_test_runs")
        listOf("most_failed_tests", "slowest_tests").forEach { field ->
            validateEntries(field) {
                if ((get("test_name") as? JsonPrimitive)?.isString != true) throw JsonSyntaxException("Expected test_name")
                requireCounts("failed_runs", "total_runs")
            }
        }
        validateEntries("test_runs") {
            requireCounts("pipeline_number")
            requireNumber("success_rate")
            val counts = get("test_counts") as? JsonObject ?: throw JsonSyntaxException("Expected test_counts")
            counts.requireCounts("error", "failure", "skipped", "success", "total")
        }
    }

    private fun JsonObject.validateEntries(field: String, validateEntry: JsonObject.() -> Unit) {
        val entries = get(field) as? JsonArray ?: throw JsonSyntaxException("Expected an array for $field")
        entries.forEachIndexed { index, entry ->
            if (entry !is JsonObject) throw JsonSyntaxException("Expected an object at $field[$index]")
            entry.validateEntry()
        }
    }

    private fun JsonObject.requireCounts(vararg fields: String) {
        fields.forEach { field ->
            val value = requireNumber(field)
            try {
                value.asBigDecimal.longValueExact()
            } catch (error: ArithmeticException) {
                throw JsonSyntaxException("Expected a 64-bit integer for $field", error)
            }
        }
    }

    private fun JsonObject.requireNumber(field: String): JsonPrimitive =
        (get(field) as? JsonPrimitive)?.takeIf { it.isNumber } ?: throw JsonSyntaxException("Expected a numeric $field")
}
