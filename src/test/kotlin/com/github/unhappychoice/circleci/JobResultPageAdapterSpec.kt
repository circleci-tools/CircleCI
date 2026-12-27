package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.JobListResponse
import com.github.unhappychoice.circleci.v2.response.JobResultPageAdapterFactory
import com.google.gson.GsonBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object JobResultPageAdapterSpec : Spek({
    val gson = GsonBuilder().registerTypeAdapterFactory(JobResultPageAdapterFactory()).create()

    test("skips unknown nested fields and preserves the job page wire format") {
        val json = """{"items":[],"metadata":{"items":[null]},"next_page_token":"next"}"""
        val page = gson.fromJson(json, JobListResponse::class.java)

        assertEquals(JobListResponse(emptyList(), "next"), page)
        assertEquals("""{"items":[],"next_page_token":"next"}""", gson.toJson(page))
    }
})
