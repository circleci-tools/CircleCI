package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonParseException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.stream.JsonReader

@JsonAdapter(ResultAdapterFactory::class)
sealed class ContextEnvironmentVariableUpdateResult {
    data class Metadata(val environmentVariable: EnvironmentVariable) : ContextEnvironmentVariableUpdateResult()

    data class Acknowledgment(val message: String) : ContextEnvironmentVariableUpdateResult()
}

internal fun JsonReader.readContextUpdate(): ContextEnvironmentVariableUpdateResult {
    var message: String? = null
    val metadata = readEnvironmentVariableMetadata { message = it }
    if (metadata != null) return ContextEnvironmentVariableUpdateResult.Metadata(metadata)
    return message?.let { ContextEnvironmentVariableUpdateResult.Acknowledgment(it) }
        ?: throw JsonParseException("Expected context environment variable metadata or an acknowledgment message")
}
