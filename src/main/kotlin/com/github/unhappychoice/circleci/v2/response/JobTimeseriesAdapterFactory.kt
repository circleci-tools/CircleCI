package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class JobTimeseriesAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        val json = gson.getAdapter(JsonElement::class.java)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val page = json.read(reader)
                validatePage(page)
                return delegate.fromJsonTree(page)
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validatePage(page: JsonElement) {
        if (!page.isJsonObject) throw JsonSyntaxException("Expected a job time series page")
        val token = page.asJsonObject.field("next_page_token")
        if (!token.isJsonNull) token.requireString("next_page_token")
        val items = page.asJsonObject.field("items")
        if (!items.isJsonArray) throw JsonSyntaxException("Expected an items array")
        items.asJsonArray.forEach { item ->
            if (!item.isJsonObject) throw JsonSyntaxException("Expected a job time series item")
            listOf("name", "min_started_at", "max_ended_at", "timestamp").forEach {
                item.asJsonObject.field(it).requireString(it)
            }
            validateMetrics(item.asJsonObject.field("metrics"))
        }
    }

    private fun validateMetrics(metrics: JsonElement) {
        if (!metrics.isJsonObject) throw JsonSyntaxException("Expected a metrics object")
        val counters = listOf("total_runs", "failed_runs", "successful_runs", "median_credits_used", "total_credits_used")
        counters.forEach { metrics.asJsonObject.field(it).requireLong(it) }
        val throughput = metrics.asJsonObject.field("throughput")
        if (!throughput.isJsonPrimitive || !throughput.asJsonPrimitive.isNumber) {
            throw JsonSyntaxException("Expected numeric throughput")
        }
        val duration = metrics.asJsonObject.field("duration_metrics")
        if (!duration.isJsonObject) throw JsonSyntaxException("Expected a duration_metrics object")
        listOf("min", "median", "max", "p95", "total").forEach { key ->
            val value = duration.asJsonObject.field(key)
            if (!value.isJsonNull) value.requireLong(key)
        }
    }

    private fun JsonObject.field(key: String): JsonElement =
        get(key) ?: throw JsonSyntaxException("Missing job time series field: $key")

    private fun JsonElement.requireString(key: String) {
        if (!isJsonPrimitive || !asJsonPrimitive.isString) throw JsonSyntaxException("Expected a string for $key")
    }

    private fun JsonElement.requireLong(key: String) {
        if (!isJsonPrimitive || !asJsonPrimitive.isNumber || asString.toLongOrNull() == null) {
            throw JsonSyntaxException("Expected an integer for $key")
        }
    }
}
