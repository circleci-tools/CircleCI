package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonPrimitive
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class ProjectSummaryAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        val elements = gson.getAdapter(JsonElement::class.java)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val path = reader.path
                val entry = elements.read(reader) as? JsonObject
                    ?: throw JsonParseException("Expected an object at $path")
                validate(entry, path, type.rawType)
                return delegate.fromJsonTree(entry)
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(entry: JsonObject, path: String, type: Class<*>) {
        if (type == ProjectWorkflowsPageData.ProjectData::class.java) {
            validateValues(entry, path, projectFields)
            return
        }
        entry.requireString(path, "workflow_name")
        if (type == ProjectWorkflowsPageData.ProjectWorkflowBranchData::class.java) {
            entry.requireString(path, "branch")
        }
        validateValues(entry, path, workflowFields)
    }

    private fun JsonObject.requireString(path: String, field: String) {
        if ((get(field) as? JsonPrimitive)?.isString != true) {
            throw JsonParseException("Expected a string at $path.$field")
        }
    }

    private fun validateValues(entry: JsonObject, path: String, fields: List<String>) {
        listOf("metrics", "trends").forEach { group ->
            val values = entry.get(group).requiredObject("$path.$group")
            fields.forEach { field ->
                val fieldPath = "$path.$group.$field"
                val value = values.get(field) as? JsonPrimitive
                if (value?.isNumber != true) throw JsonParseException("Expected a number at $fieldPath")
                if (group == "metrics" && field in longMetrics) value.requireLong(fieldPath)
            }
        }
    }

    private fun JsonPrimitive.requireLong(path: String) {
        val message = "Expected a signed 64-bit integer at $path"
        val number = asString.toBigDecimalOrNull() ?: throw JsonParseException(message)
        try {
            number.longValueExact()
        } catch (error: ArithmeticException) {
            throw JsonParseException(message, error)
        }
    }

    private fun JsonElement?.requiredObject(path: String): JsonObject =
        this as? JsonObject ?: throw JsonParseException("Expected an object at $path")

    private val longMetrics = setOf("total_runs", "total_credits_used", "total_duration_secs")
    private val commonFields = listOf("total_runs", "total_credits_used", "success_rate")
    private val projectFields = commonFields + listOf("total_duration_secs", "throughput")
    private val workflowFields = commonFields + "p95_duration_secs"
}
