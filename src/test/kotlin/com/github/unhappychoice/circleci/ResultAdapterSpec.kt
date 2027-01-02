package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ContextEnvironmentVariableUpdateResult
import com.github.unhappychoice.circleci.v2.response.EnvironmentVariable
import com.github.unhappychoice.circleci.v2.response.PipelineRunBody
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
import com.github.unhappychoice.circleci.v2.response.ResultAdapterFactory
import com.github.unhappychoice.circleci.v2.response.TriggerNewPipelineResponse
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import java.time.OffsetDateTime

object ResultAdapterSpec : Spek({
    val gson = Gson()

    fun <T : Any> assertRoundTrip(type: Class<T>, result: T, expected: String) {
        val expectedJson = JsonParser.parseString(expected)
        listOf(gson.toJson(result, type), gson.toJson(result)).forEach { json ->
            assertEquals(expectedJson, JsonParser.parseString(json))
            assertEquals(result, gson.fromJson(json, type))
            assertEquals(result, gson.fromJson(json, result.javaClass))
        }
    }

    test("leaves the pipeline body to Gson") {
        assertNull(ResultAdapterFactory().create(gson, TypeToken.get(PipelineRunBody::class.java)))
    }

    test("skips nested unknown fields and accepts an acknowledgment when updated_at is missing") {
        val json = """
            {
              "variable": "VAR",
              "created_at": "invalid",
              "context_id": "context-id",
              "extra": [{"updated_at": "invalid", "message": "Ignored"}],
              "message": "Updated"
            }
        """.trimIndent()

        assertEquals(
            ContextEnvironmentVariableUpdateResult.Acknowledgment("Updated"),
            gson.fromJson(json, ContextEnvironmentVariableUpdateResult::class.java)
        )
    }

    test("round-trips the minimum signed 64-bit pipeline number in a trigger response") {
        assertRoundTrip(
            TriggerNewPipelineResponse::class.java,
            TriggerNewPipelineResponse(Long.MIN_VALUE, "created", "id", "2025-01-01T00:00:00Z"),
            """{"number":-9223372036854775808,"state":"created","id":"id","created_at":"2025-01-01T00:00:00Z"}"""
        )
    }

    test("round-trips a created pipeline with a 64-bit number") {
        assertRoundTrip(
            PipelineRunResult::class.java,
            PipelineRunResult.Created("id", Long.MAX_VALUE, "created", "2025-01-01T00:00:00Z"),
            """{"id":"id","number":9223372036854775807,"state":"created","created_at":"2025-01-01T00:00:00Z"}"""
        )
    }

    test("round-trips pipeline IDs and skip messages without trimming them") {
        listOf("""{"id":" pipeline-id "}""", """{"message":" Skipped "}""").forEach { json ->
            val body = gson.fromJson(json, PipelineRunBody::class.java)

            assertEquals(json, gson.toJson(body))
        }
    }

    test("omits absent pipeline fields by default") {
        assertRoundTrip(PipelineRunResult::class.java, PipelineRunResult.Created("id"), """{"id":"id"}""")
    }

    test("rejects a skip message when a created pipeline is requested") {
        assertThrows(JsonParseException::class.java) {
            gson.fromJson("""{"message":"Skipped"}""", PipelineRunResult.Created::class.java)
        }
    }

    test("round-trips a skipped pipeline") {
        assertRoundTrip(
            PipelineRunResult::class.java,
            PipelineRunResult.Skipped("Skipped"),
            """{"message":"Skipped"}"""
        )
    }

    test("round-trips flat environment variable metadata with timestamp offsets") {
        val created = "2025-01-01T00:00:00Z"
        val updated = "2025-01-02T12:34:56.123456789+09:00"
        val variable = EnvironmentVariable("VAR", OffsetDateTime.parse(created), OffsetDateTime.parse(updated), "ctx")

        val expected = """{"variable":"VAR","created_at":"$created","updated_at":"$updated","context_id":"ctx"}"""
        assertRoundTrip(EnvironmentVariable::class.java, variable, expected)
        assertRoundTrip(
            ContextEnvironmentVariableUpdateResult::class.java,
            ContextEnvironmentVariableUpdateResult.Metadata(variable),
            expected
        )
    }

    test("writes a null environment variable as JSON null") {
        assertEquals("null", gson.toJson(null, EnvironmentVariable::class.java))
    }

    test("round-trips an environment variable acknowledgment") {
        assertRoundTrip(
            ContextEnvironmentVariableUpdateResult::class.java,
            ContextEnvironmentVariableUpdateResult.Acknowledgment("Updated"),
            """{"message":"Updated"}"""
        )
    }
})
