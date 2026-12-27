package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.ResponseAdapterFactory
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object ResponseAdapterFactorySpec : Spek({
    val gson = Gson()

    test("leaves run detail references to Gson") {
        assertNull(ResponseAdapterFactory().create(gson, TypeToken.get(RunResponse.References::class.java)))
    }

    listOf(
        TriggerRunResponse::class.java to """{"data":{"id":"run"}}""",
        TriggerRunResponse::class.java to """{"data":{"id":"run","references":{"project":{"id":"project"}}}}""",
        RunListResponse.References::class.java to """
            {"project":{"id":"project"},"event":{"attributes":{"vcs":{"tag":"v1"}}}}
        """,
        ProjectListResponse.ProjectSummary::class.java to """
            {"id":"project","attributes":{"name":"app","is_followed":false},
             "references":{"org":{"id":"org","attributes":{"name":"team"}}}}
        """
    ).forEach { (type, json) ->
        test("round trips ${type.simpleName} with $json") {
            assertEquals(JsonParser.parseString(json), gson.toJsonTree(gson.fromJson(json, type)))
        }
    }
})
