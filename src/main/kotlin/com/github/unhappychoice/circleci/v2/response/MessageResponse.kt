package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import java.lang.reflect.Type

@JsonAdapter(MessageResponseDeserializer::class, nullSafe = false)
data class MessageResponse(
    val message: String
)

internal class MessageResponseDeserializer : JsonDeserializer<MessageResponse> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): MessageResponse {
        val message = (json as? JsonObject)?.get("message")
        if (message !is JsonPrimitive || !message.isString) {
            throw JsonSyntaxException("Expected a string message")
        }
        return MessageResponse(message.asString)
    }
}
