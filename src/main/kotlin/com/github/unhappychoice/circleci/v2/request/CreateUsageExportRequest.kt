package com.github.unhappychoice.circleci.v2.request

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.time.Duration
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField.NANO_OF_SECOND

@JsonAdapter(ScalarRequestAdapterFactory::class)
data class CreateUsageExportRequest @JvmOverloads constructor(
    @SerializedName("start") val startDate: String,
    @SerializedName("end") val endDate: String,
    @SerializedName("shared_org_ids") val sharedOrgIds: List<String>? = null
) {
    init {
        val start = parseTimestamp("start", startDate)
        val end = parseTimestamp("end", endDate)
        require(!end.isBefore(start)) { "end must not precede start." }
        require(Duration.between(start, end) <= Duration.ofDays(31)) { "end must be at most 31 days after start." }
    }

    @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(startDate: String = this.startDate, endDate: String = this.endDate): CreateUsageExportRequest =
        copy(startDate, endDate, sharedOrgIds)
}

private val timestampFormat = DateTimeFormatterBuilder()
    .parseCaseInsensitive()
    .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
    .optionalStart()
    .appendFraction(NANO_OF_SECOND, 1, 9, true)
    .optionalEnd()
    .appendOffset("+HH:MM", "Z")
    .toFormatter()
    .withResolverStyle(ResolverStyle.STRICT)

private fun parseTimestamp(field: String, value: String): OffsetDateTime =
    try {
        OffsetDateTime.parse(value, timestampFormat)
    } catch (error: DateTimeParseException) {
        throw IllegalArgumentException("$field must be a date-time with a UTC offset.", error)
    }
