package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.annotations.JsonAdapter
import java.lang.reflect.Type

@JsonAdapter(ContextEnvironmentVariableUpdateResultDeserializer::class)
sealed class ContextEnvironmentVariableUpdateResult {
    data class Metadata(val environmentVariable: EnvironmentVariable) : ContextEnvironmentVariableUpdateResult()

    data class Acknowledgment(val message: String) : ContextEnvironmentVariableUpdateResult()
}

internal class ContextEnvironmentVariableUpdateResultDeserializer :
    JsonDeserializer<ContextEnvironmentVariableUpdateResult> {
    override fun deserialize(
        json: JsonElement,
        type: Type,
        context: JsonDeserializationContext
    ): ContextEnvironmentVariableUpdateResult {
        val body = json.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw JsonParseException("Expected a context environment variable update object")
        if (listOf("variable", "created_at", "updated_at", "context_id").all { body.get(it).isStringValue() }) {
            return ContextEnvironmentVariableUpdateResult.Metadata(
                context.deserialize(body, EnvironmentVariable::class.java)
            )
        }
        val message = body.get("message")
        if (message.isStringValue()) return ContextEnvironmentVariableUpdateResult.Acknowledgment(message.asString)
        throw JsonParseException("Expected context environment variable metadata or an acknowledgment message")
    }

    private fun JsonElement?.isStringValue(): Boolean = this?.isJsonPrimitive == true && asJsonPrimitive.isString
}
