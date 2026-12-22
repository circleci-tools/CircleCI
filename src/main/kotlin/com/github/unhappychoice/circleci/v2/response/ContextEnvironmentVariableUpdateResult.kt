package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonParseException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME

@JsonAdapter(ResultAdapterFactory::class)
sealed class ContextEnvironmentVariableUpdateResult {
    data class Metadata(val environmentVariable: EnvironmentVariable) : ContextEnvironmentVariableUpdateResult()

    data class Acknowledgment(val message: String) : ContextEnvironmentVariableUpdateResult()
}

private val updateFields = setOf("variable", "created_at", "updated_at", "context_id", "message")

internal fun JsonReader.readContextUpdate(): ContextEnvironmentVariableUpdateResult {
    if (peek() != JsonToken.BEGIN_OBJECT) {
        throw JsonParseException("Expected a context environment variable update object")
    }
    val fields = mutableMapOf<String, String?>()
    beginObject()
    while (hasNext()) {
        val name = nextName()
        if (name in updateFields) fields[name] = readStringOrNull() else skipValue()
    }
    endObject()
    return fields.toUpdateResult()
}

private fun JsonReader.readStringOrNull(): String? {
    if (peek() == JsonToken.STRING) return nextString()
    skipValue()
    return null
}

private fun Map<String, String?>.toUpdateResult(): ContextEnvironmentVariableUpdateResult {
    val variable = get("variable")
    val createdAt = get("created_at")
    val updatedAt = get("updated_at")
    val contextId = get("context_id")
    if (variable != null && createdAt != null && updatedAt != null && contextId != null) {
        return ContextEnvironmentVariableUpdateResult.Metadata(
            EnvironmentVariable(variable, OffsetDateTime.parse(createdAt), OffsetDateTime.parse(updatedAt), contextId)
        )
    }
    return get("message")?.let { ContextEnvironmentVariableUpdateResult.Acknowledgment(it) }
        ?: throw JsonParseException("Expected context environment variable metadata or an acknowledgment message")
}

internal fun JsonWriter.writeContextUpdate(result: ContextEnvironmentVariableUpdateResult) {
    beginObject()
    when (result) {
        is ContextEnvironmentVariableUpdateResult.Metadata -> with(result.environmentVariable) {
            name("variable").value(variable)
            name("created_at").value(createdAt.format(ISO_OFFSET_DATE_TIME))
            name("updated_at").value(updatedAt.format(ISO_OFFSET_DATE_TIME))
            name("context_id").value(contextId)
        }
        is ContextEnvironmentVariableUpdateResult.Acknowledgment -> name("message").value(result.message)
    }
    endObject()
}
