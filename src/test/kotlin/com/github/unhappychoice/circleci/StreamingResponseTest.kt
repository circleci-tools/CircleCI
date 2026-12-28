package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ContextEnvironmentVariableUpdateResult
import com.github.unhappychoice.circleci.v2.response.EnvironmentVariableListResponse
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import com.google.gson.Gson

// Run in a separate JVM with a heap too small for a million Gson number nodes.
fun main() {
    val gson = Gson()
    val unused = """"unused":{"nested":[[${"0,".repeat(999_999)}0]]}"""
    val pipeline = gson.fromJson("""{"message":"skip",$unused,"id":"id"}""", PipelineRunResult::class.java)
    check(pipeline == PipelineRunResult.Created("id"))

    val update = gson.fromJson(
        """{$unused,"message":"Updated"}""",
        ContextEnvironmentVariableUpdateResult::class.java
    )
    check(update == ContextEnvironmentVariableUpdateResult.Acknowledgment("Updated"))

    val listing = gson.fromJson(
        """
            {"items":[{
              "variable":"VAR",$unused,"context_id":"id",
              "created_at":"2025-01-02T03:04:05Z","updated_at":"2025-01-03T04:05:06Z"
            }],"next_page_token":null}
        """,
        EnvironmentVariableListResponse::class.java
    )
    check(listing.items.single().variable == "VAR")

    listOf(true, false).forEach { first ->
        fun withUnused(fields: String) = if (first) "{$unused,$fields}" else "{$fields,$unused}"

        val trigger = gson.fromJson(
            withUnused(""""data":{"id":"run","references":{"project":{"id":"project"}}}"""),
            TriggerRunResponse::class.java
        )
        check(trigger.data.id == "run" && trigger.data.references?.project?.id == "project")

        val references = withUnused(""""project":{"id":"project"},"event":{"attributes":{"vcs":{"branch":"main"}}}""")
        val runs = gson.fromJson(
            """
                {"data":[{"id":"run","references":$references,
                  "attributes":{"phase":"queued","number":1,"created_at":"2025-01-02T03:04:05Z"}}],"page":{}}
            """,
            RunListResponse::class.java
        )
        val run = runs.data.single()
        check(run.references?.project?.id == "project" && run.branch == "main")

        val project = withUnused(
            """
                "id":"project","attributes":{"name":"app","is_followed":false},
                "references":{"org":{"id":"org","attributes":{"name":"team"}}}
            """
        )
        val projects = gson.fromJson("""{"data":[$project],"page":{}}""", ProjectListResponse::class.java)
        val summary = projects.data.single()
        check(summary.attributes == ProjectListResponse.Attributes("app", false))
        check(summary.id == "project" && summary.references.org.id == "org")
    }
}
