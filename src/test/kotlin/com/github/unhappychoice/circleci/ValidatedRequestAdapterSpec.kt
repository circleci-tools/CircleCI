package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.withValidatedSnapshot
import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ValidatedRequestAdapterSpec : Spek({
    val gson = Gson()

    test("rejects a month added after timetable construction if it is invalid") {
        val months = mutableListOf("JAN")
        val timetable = CreateScheduleTimetable(1, listOf(9), daysOfMonth = listOf(1), months = months)
        months.add("FEBRUARY")

        assertThrows(IllegalArgumentException::class.java) { gson.toJson(timetable) }
    }

    test("rejects unsupported types instead of writing an unvalidated value") {
        val adapter = gson.getAdapter(String::class.java).withValidatedSnapshot()

        assertThrows(IllegalStateException::class.java) { adapter.toJson("unsupported") }
    }
})
