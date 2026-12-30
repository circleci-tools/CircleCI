package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonArray
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import java.lang.reflect.Type

internal class WebhookDeserializer : JsonDeserializer<Webhook> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): Webhook {
        val webhook = json as? JsonObject ?: throw JsonSyntaxException("Expected a webhook object")
        val scope = webhook.get("scope") as? JsonObject ?: throw JsonSyntaxException("Expected a webhook scope object")
        val events = webhook.get("events") as? JsonArray ?: throw JsonSyntaxException("Expected a webhook events array")
        return Webhook(
            id = webhook.requiredString("id"),
            name = webhook.requiredString("name"),
            url = webhook.requiredString("url"),
            createdAt = webhook.requiredString("created_at"),
            updatedAt = webhook.requiredString("updated_at"),
            signingSecret = webhook.requiredString("signing_secret"),
            scope = WebhookScope(scope.requiredString("type"), scope.requiredString("id")),
            events = events.map { it.requiredString("event") },
            isEnabled = context.deserialize(webhook.get("is_enabled"), Boolean::class.java),
            verifyTls = context.deserialize(webhook.get("verify_tls"), Boolean::class.java),
            autoDisabledAt = context.deserialize(webhook.get("auto_disabled_at"), String::class.java)
        )
    }

    private fun JsonObject.requiredString(field: String) = get(field).requiredString(field)

    private fun JsonElement?.requiredString(field: String): String {
        if (this !is JsonPrimitive || !isString) throw JsonSyntaxException("Expected a string for webhook $field")
        return asString
    }
}

internal class WebhookListDeserializer : JsonDeserializer<WebhookListResponse> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): WebhookListResponse {
        val items = (json as? JsonObject)?.get("items") as? JsonArray
            ?: throw JsonSyntaxException("Expected a webhook items array")
        return WebhookListResponse(
            items = items.map { context.deserialize<Webhook>(it, Webhook::class.java) },
            nextPageToken = context.deserialize(json.asJsonObject.get("next_page_token"), String::class.java)
        )
    }
}
