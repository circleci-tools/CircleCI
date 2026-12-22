package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonParseException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME

private const val CREATED_AT = "created_at"
private const val UPDATED_AT = "updated_at"
private const val CONTEXT_ID = "context_id"

@JsonAdapter(ResultAdapterFactory::class, nullSafe = false)
data class EnvironmentVariable(
    val variable: String,
    @SerializedName(CREATED_AT) val createdAt: OffsetDateTime,
    @SerializedName(UPDATED_AT) val updatedAt: OffsetDateTime,
    @SerializedName(CONTEXT_ID) val contextId: String
)

internal fun JsonReader.readEnvironmentVariable(): EnvironmentVariable =
    readEnvironmentVariableMetadata() ?: throw JsonParseException("Expected context environment variable metadata")

internal fun JsonReader.readEnvironmentVariableMetadata(onMessage: ((String?) -> Unit)? = null): EnvironmentVariable? {
    if (peek() != JsonToken.BEGIN_OBJECT) {
        throw JsonParseException("Expected a context environment variable object")
    }
    var variable: String? = null
    var createdAt: String? = null
    var updatedAt: String? = null
    var contextId: String? = null
    beginObject()
    while (hasNext()) {
        when (nextName()) {
            "variable" -> variable = readStringOrNull()
            CREATED_AT -> createdAt = readStringOrNull()
            UPDATED_AT -> updatedAt = readStringOrNull()
            CONTEXT_ID -> contextId = readStringOrNull()
            "message" -> if (onMessage != null) onMessage(readStringOrNull()) else skipValue()
            else -> skipValue()
        }
    }
    endObject()
    if (variable == null || createdAt == null || updatedAt == null || contextId == null) return null
    return EnvironmentVariable(variable, OffsetDateTime.parse(createdAt), OffsetDateTime.parse(updatedAt), contextId)
}

internal fun JsonWriter.writeEnvironmentVariable(metadata: EnvironmentVariable?) {
    if (metadata == null) {
        nullValue()
        return
    }
    beginObject()
    name("variable").value(metadata.variable)
    name(CREATED_AT).value(metadata.createdAt.format(ISO_OFFSET_DATE_TIME))
    name(UPDATED_AT).value(metadata.updatedAt.format(ISO_OFFSET_DATE_TIME))
    name(CONTEXT_ID).value(metadata.contextId)
    endObject()
}
