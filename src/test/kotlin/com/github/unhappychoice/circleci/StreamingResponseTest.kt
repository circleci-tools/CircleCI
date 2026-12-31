package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ContextEnvironmentVariableUpdateResult
import com.github.unhappychoice.circleci.v2.response.EnvironmentVariableListResponse
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
import com.github.unhappychoice.circleci.v2.response.WorkflowId
import com.google.gson.Gson

// Run in a separate JVM with a heap too small for a million Gson number nodes.
fun main() {
    val gson = Gson()
    val unused = """"unused":{"nested":[[${"0,".repeat(999_999)}0]]}"""
    val pipeline = gson.fromJson("""{"message":"skip",$unused,"id":"id"}""", PipelineRunResult::class.java)
    check(pipeline == PipelineRunResult.Created("id"))

    val workflowId = """"workflow_id":"rerun-id""""
    check(gson.fromJson("""{$unused,$workflowId}""", WorkflowId::class.java) == WorkflowId("rerun-id"))
    check(gson.fromJson("""{$workflowId,$unused}""", WorkflowId::class.java) == WorkflowId("rerun-id"))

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
}
