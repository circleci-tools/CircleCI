package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleTimetable
import com.github.unhappychoice.circleci.v2.response.Timetable
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ScheduleTimetableSpec : Spek({
    val weekly = CreateScheduleTimetable(1, listOf(9), daysOfWeek = listOf("MON"))
    val gson = Gson()

    test("preserves the legacy timetable JSON fields including per_hour") {
        val json = JsonParser.parseString("""
            {
              "id": "timetable-id", "attribution": "system",
              "days": ["MON", "FRI"], "hours": [8, 16], "minutes": [0, 30], "per_hour": 2
            }
        """.trimIndent())
        val timetable = Timetable("timetable-id", "system", listOf("MON", "FRI"), listOf(8, 16), listOf(0, 30), 2)

        assertEquals(timetable, gson.fromJson(json, Timetable::class.java))
        assertEquals(json, gson.toJsonTree(timetable))
    }

    listOf(0, 61).forEach { frequency ->
        test("rejects perHour $frequency on creation and update") {
            assertThrows(IllegalArgumentException::class.java) { weekly.copy(perHour = frequency) }
            assertThrows(IllegalArgumentException::class.java) { UpdateScheduleTimetable(perHour = frequency) }
        }
    }

    listOf(-1, 25).forEach { hour ->
        test("rejects hour $hour on creation and update") {
            val hours = listOf(9, hour)
            assertThrows(IllegalArgumentException::class.java) { weekly.copy(hoursOfDay = hours) }
            assertThrows(IllegalArgumentException::class.java) { UpdateScheduleTimetable(hoursOfDay = hours) }
        }
    }

    listOf(0, 32).forEach { day ->
        test("rejects day of month $day on creation and update") {
            val days = listOf(1, day)
            assertThrows(IllegalArgumentException::class.java) { CreateScheduleTimetable(1, listOf(9), daysOfMonth = days) }
            assertThrows(IllegalArgumentException::class.java) { UpdateScheduleTimetable(daysOfMonth = days) }
        }
    }

    listOf("MONDAY", "mon", "XYZ").forEach { weekday ->
        test("rejects weekday $weekday on creation and update") {
            val days = listOf("FRI", weekday)
            assertThrows(IllegalArgumentException::class.java) { weekly.copy(daysOfWeek = days) }
            assertThrows(IllegalArgumentException::class.java) { UpdateScheduleTimetable(daysOfWeek = days) }
        }
    }

    listOf("JANUARY", "jan", "XYZ").forEach { month ->
        test("rejects month $month on creation and update") {
            val months = listOf("DEC", month)
            assertThrows(IllegalArgumentException::class.java) { weekly.copy(months = months) }
            assertThrows(IllegalArgumentException::class.java) { UpdateScheduleTimetable(months = months) }
        }
    }

    test("preserves numeric boundaries in monthly timetables") {
        listOf(1, 60).forEach { frequency ->
            val hours = listOf(0, 24)
            val days = listOf(1, 31)
            val json = JsonParser.parseString("""{"per-hour":$frequency,"hours-of-day":[0,24],"days-of-month":[1,31]}""")
            assertEquals(json, gson.toJsonTree(CreateScheduleTimetable(frequency, hours, daysOfMonth = days)))
            assertEquals(json, gson.toJsonTree(UpdateScheduleTimetable(frequency, hours, daysOfMonth = days)))
        }
    }

    test("preserves all weekday and month abbreviations in a partial update") {
        val days = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
        val months = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
        val timetable = UpdateScheduleTimetable(daysOfWeek = days, months = months)
        assertEquals(gson.toJsonTree(mapOf("days-of-week" to days, "months" to months)), gson.toJsonTree(timetable))
    }
})
