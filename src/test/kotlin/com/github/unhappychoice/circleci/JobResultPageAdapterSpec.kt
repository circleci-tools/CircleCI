package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Job
import com.github.unhappychoice.circleci.v2.response.JobListResponse
import com.github.unhappychoice.circleci.v2.response.JobResultPageAdapterFactory
import com.github.unhappychoice.circleci.v2.response.TestsResponse
import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object JobResultPageAdapterSpec : Spek({
    val gson = GsonBuilder().registerTypeAdapterFactory(JobResultPageAdapterFactory()).create()

    test("rejects a null workflow job when decoded outside a page") {
        assertThrows(JsonParseException::class.java) { gson.fromJson("null", Job::class.java) }
    }

    test("rejects a null test entry when decoded outside a page") {
        assertThrows(JsonSyntaxException::class.java) { gson.fromJson("null", TestsResponse.Test::class.java) }
    }

    test("skips unknown nested fields and preserves the job page wire format") {
        val json = """{"items":[],"metadata":{"items":[null]},"next_page_token":"next"}"""
        val page = gson.fromJson(json, JobListResponse::class.java)

        assertEquals(JobListResponse(emptyList(), "next"), page)
        assertEquals("""{"items":[],"next_page_token":"next"}""", gson.toJson(page))
    }
})
