package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.github.unhappychoice.circleci.v2.response.PipelineParametersAdapter
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

/**
 * Set [clearDescription] to send an explicit JSON null when [description] is null.
 */
@JsonAdapter(UpdateScheduleParametersAdapterFactory::class)
data class UpdateScheduleParameters(
    val name: String? = null,
    val description: String? = null,
    @JsonAdapter(ScalarPipelineParametersAdapterFactory::class) @Redacted val parameters: Map<String, Any>? = null,
    val timetable: UpdateScheduleTimetable? = null,
    @SerializedName("attribution-actor") val attributionActor: ScheduleAttributionActor? = null,
    @Transient val clearDescription: Boolean = false
) {
    init {
        parameters?.let(::requireScheduleParameters)
    }

    @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        name: String? = null,
        description: String? = null,
        parameters: Map<String, Any>? = null,
        timetable: UpdateScheduleTimetable? = null,
        attributionActor: ScheduleAttributionActor? = null
    ) : this(name, description, parameters, timetable, attributionActor, clearDescription = false)

    @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        name: String? = this.name,
        description: String? = this.description,
        parameters: Map<String, Any>? = this.parameters,
        timetable: UpdateScheduleTimetable? = this.timetable,
        attributionActor: ScheduleAttributionActor? = this.attributionActor
    ): UpdateScheduleParameters = copy(
        name, description, parameters, timetable, attributionActor,
        clearDescription = this.clearDescription
    )

    override fun toString() = redactedToString(this)
}

@JsonAdapter(ValidatedRequestAdapterFactory::class)
data class UpdateScheduleTimetable(
    @SerializedName("per-hour") val perHour: Int? = null,
    @SerializedName("hours-of-day") val hoursOfDay: List<Int>? = null,
    @SerializedName("days-of-week") val daysOfWeek: List<String>? = null,
    @SerializedName("days-of-month") val daysOfMonth: List<Int>? = null,
    val months: List<String>? = null
) {
    init {
        require(daysOfWeek == null || daysOfMonth == null) {
            "daysOfWeek and daysOfMonth are mutually exclusive"
        }
        requireScheduleTimetableValues(perHour, hoursOfDay, daysOfWeek, daysOfMonth, months)
    }
}

internal class UpdateScheduleParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type).withValidatedSnapshot()
        val inputAdapter = gson.getAdapter(ScheduleUpdateInput::class.java)
        val jsonAdapter = gson.getAdapter(JsonElement::class.java)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val input = inputAdapter.read(reader)
                @Suppress("UNCHECKED_CAST")
                return UpdateScheduleParameters(
                    name = input.name,
                    description = gson.fromJson(input.description, String::class.java),
                    parameters = input.parameters,
                    timetable = input.timetable,
                    attributionActor = input.attributionActor,
                    clearDescription = input.description?.isJsonNull == true
                ) as T
            }

            override fun write(writer: JsonWriter, value: T) {
                val params = value as UpdateScheduleParameters
                if (!params.clearDescription || params.description != null) {
                    delegate.write(writer, value)
                    return
                }

                val fields = delegate.toJsonTree(value).asJsonObject
                fields.remove("description")
                writer.beginObject()
                fields.entrySet().forEach { (name, field) -> jsonAdapter.write(writer.name(name), field) }
                writeNullDescription(writer)
                writer.endObject()
            }
        }
    }

    private class ScheduleUpdateInput(
        val name: String? = null,
        // Only the description needs to distinguish a missing field from JsonNull.
        val description: JsonElement? = null,
        @JsonAdapter(PipelineParametersAdapter::class) val parameters: Map<String, Any>? = null,
        val timetable: UpdateScheduleTimetable? = null,
        @SerializedName("attribution-actor") val attributionActor: ScheduleAttributionActor? = null
    )

    private fun writeNullDescription(writer: JsonWriter) {
        val serializeNulls = writer.serializeNulls
        try {
            writer.serializeNulls = true
            writer.name("description").nullValue()
        } finally {
            writer.serializeNulls = serializeNulls
        }
    }
}
