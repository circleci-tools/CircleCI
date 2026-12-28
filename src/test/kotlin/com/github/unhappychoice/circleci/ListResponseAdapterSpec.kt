package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.ListResponseAdapterFactory
import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object ListResponseAdapterSpec : Spek({
    val gson = Gson()
    val json = JsonParser.parseString("""{"data":[],"page":{"next":"cursor"}}""")

    test("round trips an empty project listing with a next page") {
        val response = ProjectListResponse(emptyList(), ProjectListResponse.Page("cursor", null))

        assertEquals(json, gson.toJsonTree(response))
        assertEquals(response, gson.fromJson(json, ProjectListResponse::class.java))
    }

    test("round trips an empty run listing with a next page") {
        val response = RunListResponse(emptyList(), RunListResponse.Page("cursor", null))

        assertEquals(json, gson.toJsonTree(response))
        assertEquals(response, gson.fromJson(json, RunListResponse::class.java))
    }

    test("delegates standalone page decoding without requiring listing fields") {
        val adapter = ListResponseAdapterFactory().create(gson, TypeToken.get(RunListResponse.Page::class.java))

        assertEquals(RunListResponse.Page("cursor", null), adapter.fromJson("""{"next":"cursor"}"""))
    }
})
