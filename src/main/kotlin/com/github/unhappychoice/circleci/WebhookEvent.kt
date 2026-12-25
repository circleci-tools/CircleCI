package com.github.unhappychoice.circleci

sealed interface WebhookEvent {
    val id: String
    val type: String

    sealed interface Completion : WebhookEvent {
        val happenedAt: String
        val webhook: WebhookResource
        val project: WebhookProject
        val organization: WebhookResource
        val pipeline: WebhookPipeline
        val workflow: WebhookWorkflow?
    }

    data class WorkflowCompleted(
        override val id: String,
        override val happenedAt: String,
        override val webhook: WebhookResource,
        override val project: WebhookProject,
        override val organization: WebhookResource,
        override val pipeline: WebhookPipeline,
        override val workflow: WebhookWorkflow
    ) : Completion {
        override val type: String get() = WebhookCompletionKind.WORKFLOW.wireName
    }

    data class JobCompleted(
        override val id: String,
        override val happenedAt: String,
        override val webhook: WebhookResource,
        override val project: WebhookProject,
        override val organization: WebhookResource,
        override val pipeline: WebhookPipeline,
        override val workflow: WebhookWorkflow?,
        val job: WebhookJob
    ) : Completion {
        override val type: String get() = WebhookCompletionKind.JOB.wireName
    }

    data class Unknown(override val id: String, override val type: String) : WebhookEvent
}

internal enum class WebhookCompletionKind(val wireName: String) {
    WORKFLOW("workflow-completed"),
    JOB("job-completed");

    companion object {
        fun fromWireName(type: String) = entries.find { it.wireName == type }
    }
}

data class WebhookResource(val id: String, val name: String)

data class WebhookProject(val id: String, val name: String, val slug: String)

data class WebhookWorkflow(
    val id: String,
    val name: String,
    val createdAt: String,
    val url: String,
    val status: String?,
    val stoppedAt: String?
)

data class WebhookJob(
    val id: String,
    val number: Long,
    val name: String,
    val status: String,
    val startedAt: String,
    val stoppedAt: String?
)

data class WebhookPipeline(
    val id: String,
    val number: Long,
    val createdAt: String,
    val triggerType: String,
    val vcs: Map<String, Any?>?,
    @Redacted val triggerParameters: Map<String, Any?>?
) {
    override fun toString() = redactedToString(this)
}
