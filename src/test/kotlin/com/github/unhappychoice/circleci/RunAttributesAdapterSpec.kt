package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunAttributesAdapterFactory
import com.github.unhappychoice.circleci.v3.response.RunError
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.RunWarning
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object RunAttributesAdapterSpec : Spek({
    val gson = Gson()
    val createdAt = "2026-01-01T00:00:00Z"
    val errors = listOf(RunError("config", "Invalid workflow"))
    val warnings = listOf(RunWarning("config", "Check the configuration"))
    val json = JsonParser.parseString(
        """
        {
          "phase": "ended",
          "current_outcome": "errored",
          "created_at": "$createdAt",
          "number": 2147483648,
          "errors": [{"type": "config", "message": "Invalid workflow"}],
          "warnings": [{"type": "config", "message": "Check the configuration"}]
        }
        """.trimIndent()
    )

    test("round trips detail attributes using the shared wire field names") {
        val attributes = RunResponse.Attributes("ended", "errored", errors, warnings, createdAt, 2147483648L)

        assertEquals(json, gson.toJsonTree(attributes))
        assertEquals(attributes, gson.fromJson(json, RunResponse.Attributes::class.java))
    }

    test("round trips listing attributes using the shared wire field names") {
        val attributes = RunListResponse.Attributes("ended", "errored", createdAt, 2147483648L, errors, warnings)

        assertEquals(json, gson.toJsonTree(attributes))
        assertEquals(attributes, gson.fromJson(json, RunListResponse.Attributes::class.java))
    }

    test("round trips a run ID with listing metadata and references") {
        val entry = JsonParser.parseString(
            """{"id":"001","attributes":$json,"references":{"project":{"id":"project"}}}"""
        )
        val summary = gson.fromJson(entry, RunListResponse.RunSummary::class.java)

        assertEquals("001", summary.id)
        assertEquals(entry, gson.toJsonTree(summary))
    }

    listOf("null", """{"id":"run"}""", """{"id":"run","attributes":null}""").forEach { entry ->
        test("rejects a listing entry without attributes in $entry") {
            assertThrows(JsonSyntaxException::class.java) {
                gson.fromJson(entry, RunListResponse.RunSummary::class.java)
            }
        }
    }

    test("round trips a run summary with optional metadata and no references") {
        val attributes = RunListResponse.Attributes("ended", "errored", createdAt, 2147483648L, errors, warnings)
        val summary = RunListResponse.RunSummary("run-1", attributes, null)
        val entry = JsonParser.parseString("""{"id":"run-1","attributes":$json}""")

        assertEquals(entry, gson.toJsonTree(summary))
        assertEquals(summary, gson.fromJson(entry, RunListResponse.RunSummary::class.java))
    }

    val summaryJson = JsonParser.parseString(
        """{"items":[],"count_by_phase":{},"count_by_outcome":{},"total_count":0,"is_truncated":false}"""
    ).asJsonObject

    test("round trips empty workflow summaries directly and in listing attributes") {
        val workflows = RunListResponse.WorkflowSummary(emptyList(), emptyMap(), emptyMap(), 0, false)
        val listing = json.asJsonObject.deepCopy().apply { add("workflows", summaryJson) }

        val direct = gson.fromJson(summaryJson, RunListResponse.WorkflowSummary::class.java)
        val attributes = gson.fromJson(listing, RunListResponse.Attributes::class.java)

        assertEquals(workflows, direct)
        assertEquals(workflows, attributes.workflows)
        assertEquals(summaryJson, gson.toJsonTree(direct))
        assertEquals(listing, gson.toJsonTree(attributes))
    }

    test("rejects an array as a workflow summary directly and in listing attributes") {
        val summary = JsonParser.parseString("[]")
        val listing = json.asJsonObject.deepCopy().apply { add("workflows", summary) }

        val direct = assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson(summary, RunListResponse.WorkflowSummary::class.java)
        }
        val nested = assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson(listing, RunListResponse.Attributes::class.java)
        }
        assertEquals("Expected a workflow summary object", direct.message)
        assertEquals(direct.message, nested.message)
    }

    summaryJson.keySet().forEach { field ->
        listOf("omitted", "null").forEach { scenario ->
            test("rejects $scenario $field directly and in listing workflow summaries") {
                val summary = summaryJson.deepCopy()
                if (scenario == "omitted") summary.remove(field) else summary.add(field, null)
                val listing = json.asJsonObject.deepCopy().apply { add("workflows", summary) }

                val direct = assertThrows(JsonSyntaxException::class.java) {
                    gson.fromJson(summary, RunListResponse.WorkflowSummary::class.java)
                }
                val nested = assertThrows(JsonSyntaxException::class.java) {
                    gson.fromJson(listing, RunListResponse.Attributes::class.java)
                }
                assertEquals("Expected $field in workflow summary", direct.message)
                assertEquals(direct.message, nested.message)
            }
        }
    }

    test("preserves defaults when detail metadata is missing") {
        val attributes = gson.fromJson("{}", RunResponse.Attributes::class.java)

        assertEquals(RunResponse.Attributes("", null), attributes)
    }

    listOf(Long.MIN_VALUE, 0L, Long.MAX_VALUE).forEach { number ->
        test("preserves pipeline number $number in details and listings") {
            val body = """{"phase":"ended","created_at":"$createdAt","number":$number}"""

            assertEquals(number, gson.fromJson(body, RunResponse.Attributes::class.java).number)
            assertEquals(number, gson.fromJson(body, RunListResponse.Attributes::class.java).number)
        }
    }

    test("reports the field path for a nonnumeric pipeline number") {
        val error = assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("""{"number":"invalid"}""", RunResponse.Attributes::class.java)
        }

        assertEquals("Expected a pipeline number at $.number", error.message)
    }

    listOf("-9223372036854775809", "9007199254740992.5").forEach { number ->
        test("rejects pipeline number $number instead of rounding it") {
            assertThrows(JsonSyntaxException::class.java) {
                gson.fromJson("""{"number":$number}""", RunResponse.Attributes::class.java)
            }
        }
    }

    test("leaves unrelated response types to Gson") {
        assertNull(RunAttributesAdapterFactory().create(gson, TypeToken.get(RunError::class.java)))
    }

    test("rejects listing attributes without a phase") {
        val error = assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("""{"created_at":"$createdAt","number":1}""", RunListResponse.Attributes::class.java)
        }

        assertEquals("Expected a phase in run listing attributes", error.message)
    }

    test("rejects listing attributes without a creation timestamp") {
        val error = assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("""{"phase":"ended","number":1}""", RunListResponse.Attributes::class.java)
        }

        assertEquals("Expected a creation timestamp in run listing attributes", error.message)
    }

    listOf("omitted" to "", "null" to ""","number":null""").forEach { (scenario, numberField) ->
        test("rejects listing attributes when the pipeline number is $scenario") {
            val error = assertThrows(JsonSyntaxException::class.java) {
                val body = """{"phase":"ended","created_at":"$createdAt"$numberField}"""
                gson.fromJson(body, RunListResponse.Attributes::class.java)
            }

            assertEquals("Expected a pipeline number in run listing attributes", error.message)
        }
    }
})
