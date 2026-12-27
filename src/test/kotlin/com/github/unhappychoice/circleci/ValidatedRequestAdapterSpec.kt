package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.CreateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.RerunWorkflowRequest
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.UpdateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.withValidatedSnapshot
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ValidatedRequestAdapterSpec : Spek({
    val gson = Gson()

    test("rejects incompatible rerun options while decoding") {
        assertThrows(IllegalArgumentException::class.java) {
            gson.fromJson("""{"from_failed":true,"jobs":["job-id"]}""", RerunWorkflowRequest::class.java)
        }
    }

    test("rejects conflicting days in a nested timetable while decoding a schedule update") {
        val json = """{"timetable":{"days-of-week":["MON"],"days-of-month":[1]}}"""
        assertThrows(IllegalArgumentException::class.java) {
            gson.fromJson(json, UpdateScheduleParameters::class.java)
        }
    }

    test("rejects unknown events while decoding a webhook creation") {
        val json = """
            {
                "name":"hook","url":"https://example.com","signing-secret":"secret",
                "scope":{"type":"project","id":"id"},"events":["unknown"]
            }
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            gson.fromJson(json, CreateWebhookRequest::class.java)
        }
    }

    test("rejects duplicate events while decoding a webhook update") {
        assertThrows(IllegalArgumentException::class.java) {
            gson.fromJson("""{"events":["job-completed","job-completed"]}""", UpdateWebhookRequest::class.java)
        }
    }

    test("round-trips a valid rerun and rechecks jobs mutated after decoding") {
        val json = """{"jobs":["job-1","job-2"],"enable_ssh":true}"""
        val request = gson.fromJson(json, RerunWorkflowRequest::class.java)
        assertEquals(JsonParser.parseString(json), gson.toJsonTree(request))

        (request.jobs as MutableList<String>).clear()
        assertThrows(IllegalArgumentException::class.java) { gson.toJson(request) }
    }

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
