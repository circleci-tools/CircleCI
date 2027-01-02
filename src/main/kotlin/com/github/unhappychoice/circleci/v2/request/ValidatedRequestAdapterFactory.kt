package com.github.unhappychoice.circleci.v2.request

import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class ValidatedRequestAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        gson.getDelegateAdapter(this, type).withValidatedSnapshot()
}

internal fun <T> TypeAdapter<T>.withValidatedSnapshot(): TypeAdapter<T> = object : TypeAdapter<T>() {
    override fun read(reader: JsonReader): T = validatedSnapshot(this@withValidatedSnapshot.read(reader))

    override fun write(writer: JsonWriter, value: T) {
        this@withValidatedSnapshot.write(writer, validatedSnapshot(value))
    }
}

// Data class copies run constructor checks on the collections we return or serialize.
@Suppress("UNCHECKED_CAST")
private fun <T> validatedSnapshot(value: T): T = when (value) {
    is CreateScheduleParameters -> value.copy(parameters = value.parameters.toMap())
    is UpdateScheduleParameters -> value.copy(parameters = value.parameters?.toMap())
    is CreateScheduleTimetable -> value.copy(
        hoursOfDay = value.hoursOfDay.toList(),
        daysOfWeek = value.daysOfWeek?.toList(),
        daysOfMonth = value.daysOfMonth?.toList(),
        months = value.months?.toList()
    )
    is UpdateScheduleTimetable -> value.copy(
        hoursOfDay = value.hoursOfDay?.toList(),
        daysOfWeek = value.daysOfWeek?.toList(),
        daysOfMonth = value.daysOfMonth?.toList(),
        months = value.months?.toList()
    )
    is CreateWebhookRequest -> value.copy(events = value.events.toList())
    is UpdateWebhookRequest -> value.copy(events = value.events?.toList())
    is RerunWorkflowRequest -> value.copy(jobs = value.jobs?.toList())
    else -> error("Unsupported request type")
} as T
