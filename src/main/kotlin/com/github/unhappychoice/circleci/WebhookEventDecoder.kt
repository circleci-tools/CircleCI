package com.github.unhappychoice.circleci

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import com.google.gson.ToNumberPolicy
import com.google.gson.reflect.TypeToken
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Decodes a UTF-8 CircleCI webhook body, returning null for invalid JSON or invalid required fields.
 * Unknown event types retain their event ID and wire type. Verify the signature on the original
 * [payload] with [isValidSignature] before calling this function in a webhook receiver.
 */
fun decodeWebhookEvent(payload: ByteArray): WebhookEvent? = try {
    val json = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString()
    val event = webhookGson.fromJson(json, JsonObject::class.java)
    event?.toEvent()
} catch (_: CharacterCodingException) {
    null
} catch (_: JsonParseException) {
    null
}

private val webhookGson = GsonBuilder()
    .setStrictness(Strictness.STRICT)
    .setObjectToNumberStrategy(ToNumberPolicy.BIG_DECIMAL)
    .create()
private val metadataType = object : TypeToken<Map<String, Any?>>() {}

private fun JsonObject.toEvent(): WebhookEvent {
    val id = requiredText("id")
    return when (val type = requiredText("type")) {
        "workflow-completed" -> WebhookEvent.WorkflowCompleted(
            id, requiredText("happened_at"), resource("webhook"), project(), resource("organization"),
            pipeline(), requiredObject("workflow").toWorkflow(statusRequired = true)
        )
        "job-completed" -> WebhookEvent.JobCompleted(
            id, requiredText("happened_at"), resource("webhook"), project(), resource("organization"),
            pipeline(), optionalObject("workflow")?.toWorkflow(statusRequired = false), job()
        )
        else -> WebhookEvent.Unknown(id, type)
    }
}

private fun JsonObject.resource(key: String) = requiredObject(key).run {
    WebhookResource(requiredText("id"), requiredText("name"))
}

private fun JsonObject.project() = requiredObject("project").run {
    WebhookProject(requiredText("id"), requiredText("name"), requiredText("slug"))
}

private fun JsonObject.pipeline() = requiredObject("pipeline").run {
    WebhookPipeline(
        requiredText("id"), requiredNumber("number"), requiredText("created_at"),
        requiredObject("trigger").requiredText("type"), metadata("vcs"), metadata("trigger_parameters")
    )
}

private fun JsonObject.toWorkflow(statusRequired: Boolean) =
    WebhookWorkflow(
        requiredText("id"), requiredText("name"), requiredText("created_at"), requiredText("url"),
        if (statusRequired) requiredText("status") else optionalText("status"), optionalText("stopped_at")
    )

private fun JsonObject.job() = requiredObject("job").run {
    WebhookJob(
        requiredText("id"), requiredNumber("number"), requiredText("name"), requiredText("status"),
        requiredText("started_at"), optionalText("stopped_at")
    )
}

private fun JsonObject.requiredText(key: String): String =
    optionalText(key)?.takeIf(String::isNotBlank) ?: throw invalidField(key)

private fun JsonObject.optionalText(key: String): String? = presentValue(key)?.let { value ->
    if (value.isJsonPrimitive && value.asJsonPrimitive.isString) value.asString else throw invalidField(key)
}

private fun JsonObject.requiredNumber(key: String): Long =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.let { it.asString.toLongOrNull() } ?: throw invalidField(key)

private fun JsonObject.requiredObject(key: String): JsonObject = optionalObject(key) ?: throw invalidField(key)

private fun JsonObject.optionalObject(key: String): JsonObject? = presentValue(key)?.let {
    if (it.isJsonObject) it.asJsonObject else throw invalidField(key)
}

private fun JsonObject.presentValue(key: String): JsonElement? = get(key)?.takeUnless { it.isJsonNull }

private fun JsonObject.metadata(key: String): Map<String, Any?>? =
    optionalObject(key)?.let { webhookGson.fromJson(it, metadataType) }

private fun invalidField(key: String) = JsonParseException("Invalid webhook field: $key")
