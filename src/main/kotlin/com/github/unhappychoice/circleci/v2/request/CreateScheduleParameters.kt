package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(ValidatedRequestAdapterFactory::class)
data class CreateScheduleParameters(
    val name: String,
    val timetable: CreateScheduleTimetable,
    @SerializedName("attribution-actor") val attributionActor: ScheduleAttributionActor,
    @JsonAdapter(ScalarPipelineParametersAdapterFactory::class)
    @Redacted val parameters: Map<String, Any>,
    val description: String? = null
) {
    init {
        requireScheduleParameters(parameters)
    }

    override fun toString() = redactedToString(this)
}

@JsonAdapter(ValidatedRequestAdapterFactory::class)
data class CreateScheduleTimetable(
    @SerializedName("per-hour") val perHour: Int,
    @SerializedName("hours-of-day") val hoursOfDay: List<Int>,
    @SerializedName("days-of-week") val daysOfWeek: List<String>? = null,
    @SerializedName("days-of-month") val daysOfMonth: List<Int>? = null,
    val months: List<String>? = null
) {
    init {
        require((daysOfWeek != null) xor (daysOfMonth != null)) {
            "Specify exactly one of daysOfWeek or daysOfMonth."
        }
        requireScheduleTimetableValues(perHour, hoursOfDay, daysOfWeek, daysOfMonth, months)
    }
}

enum class ScheduleAttributionActor {
    @SerializedName("current")
    CURRENT,

    @SerializedName("system")
    SYSTEM
}

internal fun requireScheduleParameters(parameters: Map<String, Any>) {
    requireScalarParameters(parameters)
    require("branch" in parameters || "tag" in parameters) {
        "Schedule parameters must include a branch or tag."
    }
}

private val scheduleWeekdays = setOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
private val scheduleMonths = setOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

internal fun requireScheduleTimetableValues(
    perHour: Int?,
    hoursOfDay: List<Int>?,
    daysOfWeek: List<String>?,
    daysOfMonth: List<Int>?,
    months: List<String>?
) {
    require(perHour == null || perHour in 1..60) { "perHour must be between 1 and 60." }
    require(hoursOfDay.orEmpty().all { it in 0..24 }) { "hoursOfDay values must be between 0 and 24." }
    require(daysOfWeek.orEmpty().all { it in scheduleWeekdays }) { "daysOfWeek values must be in $scheduleWeekdays." }
    require(daysOfMonth.orEmpty().all { it in 1..31 }) { "daysOfMonth values must be between 1 and 31." }
    require(months.orEmpty().all { it in scheduleMonths }) { "months values must be in $scheduleMonths." }
}
