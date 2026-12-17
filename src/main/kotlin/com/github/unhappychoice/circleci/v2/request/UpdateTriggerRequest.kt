package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.Gson
import com.google.gson.ToNumberPolicy
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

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

    data class EventSource(
        val webhook: CreateTriggerRequest.EventSource.Webhook? = null,
        val schedule: CreateTriggerRequest.EventSource.Schedule? = null
    )
}

internal class TriggerParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.newBuilder()
            .setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
            .create()
            .getAdapter(type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T = delegate.read(reader)

            override fun write(writer: JsonWriter, value: T) {
                val serializeNulls = writer.serializeNulls
                try {
                    writer.serializeNulls = true
                    delegate.write(writer, value)
                } finally {
                    writer.serializeNulls = serializeNulls
                }
            }
        }
    }
}
