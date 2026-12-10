package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.SerializedName

data class CreateScheduleParameters(
    val name: String,
    val timetable: CreateScheduleTimetable,
    @SerializedName("attribution-actor") val attributionActor: ScheduleAttributionActor,
    @Redacted val parameters: Map<String, Any>,
    val description: String? = null
) {
    override fun toString() = redactedToString(this)
}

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
    }
}

enum class ScheduleAttributionActor {
    @SerializedName("current")
    CURRENT,

    @SerializedName("system")
    SYSTEM
}
