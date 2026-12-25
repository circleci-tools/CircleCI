package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.WebhookCompletionKind
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(ValidatedRequestAdapterFactory::class)
data class CreateWebhookRequest(
    val name: String,
    @Redacted val url: String,
    @SerializedName("signing-secret") @Redacted val signingSecret: String,
    @SerializedName("scope") val scope: WebhookScopeRequest,
    val events: List<String>,
    @SerializedName("verify-tls") val verifyTls: Boolean = true,
    @SerializedName("is-enabled") val isEnabled: Boolean? = null
) {
    init {
        requireWebhookEvents(events)
    }

    @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String,
        url: String,
        signingSecret: String,
        scope: WebhookScopeRequest,
        events: List<String>,
        verifyTls: Boolean = true
    ) : this(name, url, signingSecret, scope, events, verifyTls, isEnabled = null)

    @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        name: String = this.name,
        url: String = this.url,
        signingSecret: String = this.signingSecret,
        scope: WebhookScopeRequest = this.scope,
        events: List<String> = this.events,
        verifyTls: Boolean = this.verifyTls
    ): CreateWebhookRequest = copy(
        name, url, signingSecret, scope, events, verifyTls,
        isEnabled = this.isEnabled
    )

    override fun toString() = redactedToString(this)
}

data class WebhookScopeRequest(
    val type: String,
    val id: String
)

internal fun requireWebhookEvents(events: List<String>) {
    require(events.all { WebhookCompletionKind.fromWireName(it) != null }) {
        "Webhook events must be ${WebhookCompletionKind.entries.joinToString(" or ") { it.wireName }}."
    }
    require(events.distinct().size == events.size) { "Webhook events must be unique." }
}
