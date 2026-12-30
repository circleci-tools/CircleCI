package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.WorkflowId
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ResponseIdentifierSpec : Spek({
    val gson = Gson()
    val attributes = """{"phase":"ended","created_at":"2026-01-01T00:00:00Z","number":1}"""

    fun trigger(run: JsonObject) =
        gson.fromJson("""{"data":$run}""", TriggerRunResponse::class.java).data

    fun listing(run: JsonObject, workflows: String? = null): RunListResponse.RunSummary {
        val metadata = JsonParser.parseString(attributes).asJsonObject
        workflows?.let { metadata.add("workflows", JsonParser.parseString(it)) }
        run.add("attributes", metadata)
        return gson.fromJson("""{"data":[$run],"page":{}}""", RunListResponse::class.java).data.single()
    }

    fun runWithProject(project: JsonObject) = JsonParser.parseString(
        """{"id":"run","references":{"project":$project}}"""
    ).asJsonObject

    fun checkIdentifier(path: String, resource: String, field: String = "id", decode: (JsonObject) -> String?) {
        test("$path preserves surrounding whitespace in a valid $resource ID") {
            assertEquals(" 001 ", decode(JsonObject().apply { addProperty(field, " 001 ") }))
        }

        listOf(
            "{}",
            """{"$field":null}""",
            """{"$field":"  "}""",
            """{"$field":123}""",
            """{"$field":true}"""
        ).forEach { json ->
            test("$path identifies an invalid $resource ID in $json") {
                val error = assertThrows(JsonSyntaxException::class.java) {
                    decode(JsonParser.parseString(json).asJsonObject)
                }
                assertEquals("Expected a nonblank string $resource ID", error.message)
            }
        }
    }

    checkIdentifier("run creation", "run") { trigger(it).id }
    checkIdentifier("run listing", "run") { listing(it).id }
    checkIdentifier("run creation", "project") { trigger(runWithProject(it)).references?.project?.id }
    checkIdentifier("run listing", "project") { listing(runWithProject(it)).references?.project?.id }
    checkIdentifier("workflow summary", "workflow") {
        val run = JsonObject().apply { addProperty("id", "run") }
        val workflows = """{"items":[$it],"count_by_phase":{},"count_by_outcome":{},"total_count":1,"is_truncated":false}"""
        listing(run, workflows).attributes.workflows?.items?.single()?.id
    }
    checkIdentifier("workflow rerun", "workflow", "workflow_id") {
        gson.fromJson(it, WorkflowId::class.java).workflowId
    }
})
