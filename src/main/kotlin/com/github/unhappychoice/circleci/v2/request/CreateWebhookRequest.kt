package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.WebhookCompletionKind
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.net.URI
import java.net.URISyntaxException

@JsonAdapter(CreateWebhookRequestAdapterFactory::class)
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
        requireWebhookUrl(url)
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

internal fun requireWebhookUrl(url: String) {
    val message = "Webhook URL must be a valid HTTPS URL."
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        throw IllegalArgumentException(message)
    }
    require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
        (uri.port == -1 || uri.port in 1..65535)) { message }
}

internal fun requireWebhookEvents(events: List<String>) {
    require(events.all { WebhookCompletionKind.fromWireName(it) != null }) {
        "Webhook events must be ${WebhookCompletionKind.entries.joinToString(" or ") { it.wireName }}."
    }
    require(events.distinct().size == events.size) { "Webhook events must be unique." }
}

internal class CreateWebhookRequestAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type).withValidatedSnapshot()
        val inputAdapter = gson.getAdapter(WebhookInput::class.java)
        return object : TypeAdapter<T>() {
            @Suppress("UNCHECKED_CAST")
            override fun read(reader: JsonReader): T = inputAdapter.read(reader).toRequest() as T

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private class WebhookInput(
        val name: String? = null,
        val url: String? = null,
        @SerializedName("signing-secret") val signingSecret: String? = null,
        @SerializedName("scope") val scope: WebhookScopeRequest? = null,
        val events: List<String>? = null,
        @SerializedName("verify-tls") val verifyTls: Boolean? = null,
        @SerializedName("is-enabled") val isEnabled: Boolean? = null
    ) {
        fun toRequest(): CreateWebhookRequest {
            requireNotNull(name)
            requireNotNull(url)
            requireNotNull(signingSecret)
            requireNotNull(scope)
            requireNotNull(events)
            return if (verifyTls == null) {
                CreateWebhookRequest(name, url, signingSecret, scope, events, isEnabled = isEnabled)
            } else {
                CreateWebhookRequest(name, url, signingSecret, scope, events, verifyTls, isEnabled)
            }
        }
    }
}
