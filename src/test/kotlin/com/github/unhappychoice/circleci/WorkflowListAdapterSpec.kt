package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import com.github.unhappychoice.circleci.v2.response.WorkflowListAdapterFactory
import com.github.unhappychoice.circleci.v2.response.WorkflowListResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object WorkflowListAdapterSpec : Spek({
    val gson = Gson()

    test("leaves individual workflows to Gson") {
        assertNull(WorkflowListAdapterFactory().create(gson, TypeToken.get(Workflow::class.java)))
    }

    test("round-trips a workflow page with an opaque pagination token") {
        val page = WorkflowListResponse(emptyList(), " a+/b== ")
        val json = gson.toJson(page)

        assertEquals(JsonParser.parseString("""{"items":[],"next_page_token":" a+/b== "}"""), JsonParser.parseString(json))
        assertEquals(page, gson.fromJson(json, WorkflowListResponse::class.java))
    }
})
