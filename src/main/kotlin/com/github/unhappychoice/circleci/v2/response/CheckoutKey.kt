package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type
import java.time.OffsetDateTime

@JsonAdapter(CheckoutKeyDeserializer::class, nullSafe = false)
data class CheckoutKey(
    @SerializedName("public-key")
    val publicKey: String,
    val type: String,
    val fingerprint: String,
    val preferred: Boolean,
    @SerializedName("created-at")
    val createdAt: OffsetDateTime
)

internal class CheckoutKeyDeserializer : JsonDeserializer<CheckoutKey> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): CheckoutKey {
        val key = json as? JsonObject ?: throw JsonSyntaxException("Expected a checkout key object")
        val preferred = key.get("preferred") as? JsonPrimitive
        if (preferred == null || !preferred.isBoolean) throw JsonSyntaxException("Expected a boolean preferred in checkout key")
        return CheckoutKey(
            publicKey = key.requiredString("public-key"),
            type = key.requiredString("type"),
            fingerprint = key.requiredString("fingerprint"),
            preferred = preferred.asBoolean,
            createdAt = OffsetDateTime.parse(key.requiredString("created-at"))
        )
    }

    private fun JsonObject.requiredString(field: String): String {
        val value = get(field) as? JsonPrimitive
        if (value == null || !value.isString) throw JsonSyntaxException("Expected a string $field in checkout key")
        return value.asString
    }
}
