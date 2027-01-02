package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.lang.reflect.Type

internal class ScheduleAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val value = delegate.read(reader) ?: throw JsonParseException("Expected a non-null schedule response")
                when (value) {
                    is Schedule -> validate(value)
                    is ScheduleListResponse -> required("items", value.items)
                }
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(schedule: Schedule) {
        required("id", schedule.id)
        required("created-at", schedule.createdAt)
        required("updated-at", schedule.updatedAt)
        required("project-slug", schedule.projectSlug)
        required("name", schedule.name)
        required("parameters", schedule.parameters)
        required("timetable", schedule.timetable)
        val actor = required("actor", schedule.actor)
        required("actor.id", actor.id)
        required("actor.login", actor.login)
        required("actor.name", actor.name)
    }
}

internal class ScheduleTimetableDeserializer : JsonDeserializer<ScheduleTimetable> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): ScheduleTimetable {
        val fields = context.deserialize<Fields>(json, Fields::class.java)
        return ScheduleTimetable(
            required("timetable.per-hour", fields.perHour),
            required("timetable.hours-of-day", fields.hoursOfDay).requireEntries("hours-of-day"),
            fields.daysOfWeek?.requireEntries("days-of-week"),
            fields.daysOfMonth?.requireEntries("days-of-month"),
            fields.months?.requireEntries("months")
        )
    }

    private data class Fields(
        @SerializedName("per-hour") val perHour: Int? = null,
        @SerializedName("hours-of-day") val hoursOfDay: List<Int?>? = null,
        @SerializedName("days-of-week") val daysOfWeek: List<String?>? = null,
        @SerializedName("days-of-month") val daysOfMonth: List<Int?>? = null,
        val months: List<String?>? = null
    )

    private fun <T : Any> List<T?>.requireEntries(field: String): List<T> =
        mapIndexed { index, value -> required("timetable.$field[$index]", value) }
}

private fun <T : Any> required(field: String, value: T?): T =
    value ?: throw JsonParseException("Expected a non-null schedule field: $field")
