package com.github.unhappychoice.circleci.v1.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(CheckoutKeyDeserializer::class, nullSafe = false)
data class CheckoutKey(
    val type: String,
    val preferred: Boolean,
    @SerializedName(value = "created_at", alternate = ["time"])
    val created_at: String,
    val fingerprint: String,
    val public_key: String
)

internal class CheckoutKeyDeserializer : JsonDeserializer<CheckoutKey> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): CheckoutKey {
        val key = json as? JsonObject ?: throw JsonSyntaxException("Expected a checkout key object")
        val preferred = key.get("preferred")
        if (preferred !is JsonPrimitive || !preferred.isBoolean) {
            throw JsonSyntaxException("Expected a boolean preferred in checkout key")
        }
        return CheckoutKey(
            type = key.requiredString("type"),
            preferred = preferred.asBoolean,
            created_at = key.requiredString(if (key.has("created_at")) "created_at" else "time"),
            fingerprint = key.requiredString("fingerprint"),
            public_key = key.requiredString("public_key")
        )
    }

    private fun JsonObject.requiredString(field: String): String {
        val value = get(field)
        if (value !is JsonPrimitive || !value.isString) {
            throw JsonSyntaxException("Expected a string $field in checkout key")
        }
        return value.asString
    }
}
