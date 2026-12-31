package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.github.unhappychoice.circleci.v2.response.NullPreservingParametersAdapter
import com.github.unhappychoice.circleci.v2.response.pipelineParametersAdapter
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken

@JsonAdapter(ScalarRequestAdapterFactory::class)
data class UpdateTriggerRequest(
    @SerializedName("event_preset")
    val eventPreset: String? = null,
    @SerializedName("checkout_ref")
    val checkoutRef: String? = null,
    @SerializedName("config_ref")
    val configRef: String? = null,
    @SerializedName("event_name")
    val eventName: String? = null,
    val disabled: Boolean? = null,
    @SerializedName("event_source")
    val eventSource: EventSource? = null,
    @JsonAdapter(TriggerParametersAdapterFactory::class)
    @Redacted val parameters: Map<String, Any?>? = null
) {
    override fun toString() = redactedToString(this)

    init {
        require(isSupportedTriggerPreset(eventPreset)) { "Unsupported event_preset" }
    }

    data class EventSource(
        val webhook: CreateTriggerRequest.EventSource.Webhook? = null,
        val schedule: CreateTriggerRequest.EventSource.Schedule? = null
    )
}

internal class TriggerParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        NullPreservingParametersAdapter(gson.newBuilder().pipelineParametersAdapter(type))
}
