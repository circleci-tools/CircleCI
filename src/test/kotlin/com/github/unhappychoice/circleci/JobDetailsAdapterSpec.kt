package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.JobDetails
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object JobDetailsAdapterSpec : Spek({
    val gson = Gson()

    test("preserves the job details schema when serializing a decoded response") {
        val json = JsonParser.parseString(jobDetailsJson("gh/example/project"))
        val details = gson.fromJson(json, JobDetails::class.java)

        assertEquals(json, gson.toJsonTree(details))
    }

    test("rejects a null job before returning details") {
        val error = assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("null", JobDetails::class.java)
        }

        assertEquals("Expected a non-null job details field: job", error.message)
    }
})
