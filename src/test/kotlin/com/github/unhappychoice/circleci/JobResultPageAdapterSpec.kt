package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact.ArtifactListResponse
import com.github.unhappychoice.circleci.v2.response.JobListResponse
import com.github.unhappychoice.circleci.v2.response.JobResultPageAdapterFactory
import com.github.unhappychoice.circleci.v2.response.TestsResponse
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object JobResultPageAdapterSpec : Spek({
    val gson = GsonBuilder().registerTypeAdapterFactory(JobResultPageAdapterFactory()).create()

    listOf(JobListResponse::class.java, TestsResponse::class.java, ArtifactListResponse::class.java).forEach { type ->
        test("ignores unknown fields and preserves the JSON format of ${type.simpleName}") {
            val json = """{"metadata":{"count":0},"items":[],"next_page_token":"next"}"""
            val page = gson.fromJson(json, type)

            assertEquals(JsonParser.parseString("""{"items":[],"next_page_token":"next"}"""), gson.toJsonTree(page))
        }
    }
})
