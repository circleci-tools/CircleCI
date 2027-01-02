package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact.ArtifactListResponse
import com.github.unhappychoice.circleci.v2.response.Job
import com.github.unhappychoice.circleci.v2.response.JobListResponse
import com.github.unhappychoice.circleci.v2.response.JobResultPageAdapterFactory
import com.github.unhappychoice.circleci.v2.response.TestsResponse
import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object JobResultPageAdapterSpec : Spek({
    val gson = GsonBuilder().registerTypeAdapterFactory(JobResultPageAdapterFactory()).create()

    test("rejects a null workflow job outside a page") {
        val error = assertThrows(JsonParseException::class.java) { gson.fromJson("null", Job::class.java) }
        assertEquals("Expected a non-null workflow job", error.message)
    }

    test("rejects a non-object job test outside a page") {
        val error = assertThrows(JsonSyntaxException::class.java) { gson.fromJson("[]", TestsResponse.Test::class.java) }
        assertEquals("Expected a job test object", error.message)
    }

    listOf(JobListResponse::class.java, TestsResponse::class.java, ArtifactListResponse::class.java).forEach { type ->
        test("ignores unknown fields and preserves the JSON format of ${type.simpleName}") {
            val json = """{"metadata":{"count":0},"items":[],"next_page_token":"next"}"""
            val page = gson.fromJson(json, type)

            assertEquals(JsonParser.parseString("""{"items":[],"next_page_token":"next"}"""), gson.toJsonTree(page))
        }
    }
})
