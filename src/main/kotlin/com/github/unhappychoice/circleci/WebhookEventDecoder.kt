package com.github.unhappychoice.circleci

import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import com.google.gson.ToNumberPolicy
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException

/**
 * Decodes a UTF-8 CircleCI webhook body, returning null for invalid JSON or invalid required fields.
 * Unknown event types retain their event ID and wire type. Verify the signature on the original
 * [payload] with [isValidSignature] before calling this function in a webhook receiver.
 */
fun decodeWebhookEvent(payload: ByteArray): WebhookEvent? = try {
    payload.validateWebhookStrings()
    // Resolve the type first so even metadata preceding an unknown type can be skipped.
    val envelope = payload.readWebhook { fields("id", "type") }
    val id = envelope.required("id")
    val type = envelope.required("type")
    when (val kind = WebhookCompletionKind.fromWireName(type)) {
        null -> WebhookEvent.Unknown(id, type)
        else -> payload.readWebhook { completion(id, kind) }
    }
} catch (_: IOException) {
    null
} catch (_: JsonParseException) {
    null
}

private fun JsonReader.completion(id: String, kind: WebhookCompletionKind): WebhookEvent.Completion {
    var webhook: WebhookResource? = null
    var project: WebhookProject? = null
    var organization: WebhookResource? = null
    var pipeline: WebhookPipeline? = null
    var workflow: WebhookWorkflow? = null
    var job: WebhookJob? = null
    val event = fields("happened_at") { key ->
        when (key) {
            "webhook" -> webhook = resource()
            "project" -> project = project()
            "organization" -> organization = resource()
            "pipeline" -> pipeline = pipeline()
            "workflow" -> workflow = if (readNull()) null else workflow(kind)
            "job" -> if (kind == WebhookCompletionKind.JOB) job = job() else skipValue()
            else -> skipValue()
        }
    }
    val happenedAt = event.required("happened_at")
    val hook = webhook ?: throw invalidField("webhook")
    val repo = project ?: throw invalidField("project")
    val org = organization ?: throw invalidField("organization")
    val run = pipeline ?: throw invalidField("pipeline")
    return when (kind) {
        WebhookCompletionKind.WORKFLOW -> WebhookEvent.WorkflowCompleted(
            id, happenedAt, hook, repo, org, run, workflow ?: throw invalidField("workflow")
        )
        WebhookCompletionKind.JOB -> WebhookEvent.JobCompleted(
            id, happenedAt, hook, repo, org, run, workflow, job ?: throw invalidField("job")
        )
    }
}

private fun JsonReader.resource() = fields("id", "name").run {
    WebhookResource(required("id"), required("name"))
}

private fun JsonReader.project() = fields("id", "name", "slug").run {
    WebhookProject(required("id"), required("name"), required("slug"))
}

private fun JsonReader.workflow(kind: WebhookCompletionKind) =
    fields("id", "name", "created_at", "url", "status", "stopped_at").run {
        WebhookWorkflow(
            required("id"), required("name"), required("created_at"), required("url"),
            when (kind) {
                WebhookCompletionKind.WORKFLOW -> required("status")
                WebhookCompletionKind.JOB -> get("status")
            },
            get("stopped_at")
        )
    }

private fun JsonReader.job(): WebhookJob {
    var number: Long? = null
    val job = fields("id", "name", "status", "started_at", "stopped_at") { key ->
        if (key == "number") number = readNumber() else skipValue()
    }
    return WebhookJob(
        job.required("id"), number ?: throw invalidField("number"), job.required("name"),
        job.required("status"), job.required("started_at"), job["stopped_at"]
    )
}

private fun JsonReader.pipeline(): WebhookPipeline {
    var number: Long? = null
    var triggerType: String? = null
    var vcs: Map<String, Any?>? = null
    var triggerParameters: Map<String, Any?>? = null
    val pipeline = fields("id", "created_at") { key ->
        when (key) {
            "number" -> number = readNumber()
            "trigger" -> triggerType = fields("type").required("type")
            "vcs" -> vcs = metadata(key)
            "trigger_parameters" -> triggerParameters = metadata(key)
            else -> skipValue()
        }
    }
    return WebhookPipeline(
        pipeline.required("id"), number ?: throw invalidField("number"), pipeline.required("created_at"),
        triggerType ?: throw invalidField("trigger"), vcs, triggerParameters
    )
}

private val metadataAdapter = GsonBuilder()
    .setObjectToNumberStrategy(ToNumberPolicy.BIG_DECIMAL)
    .create()
    .getAdapter(object : TypeToken<Map<String, Any?>>() {})

private fun JsonReader.metadata(key: String): Map<String, Any?>? = when {
    readNull() -> null
    peek() == JsonToken.BEGIN_OBJECT -> metadataAdapter.read(this)
    else -> throw invalidField(key)
}
