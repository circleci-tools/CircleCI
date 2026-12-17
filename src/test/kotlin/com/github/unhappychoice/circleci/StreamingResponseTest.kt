package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ContextEnvironmentVariableUpdateResult
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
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
}
