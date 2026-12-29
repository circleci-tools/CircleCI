package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Context
import com.github.unhappychoice.circleci.v2.response.ContextListAdapterFactory
import com.github.unhappychoice.circleci.v2.response.ContextListResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object ContextListAdapterSpec : Spek({
    val gson = Gson()

    test("leaves individual contexts to Gson") {
        assertNull(ContextListAdapterFactory().create(gson, TypeToken.get(Context::class.java)))
    }

    test("round-trips a context page with an opaque pagination token") {
        val page = ContextListResponse(emptyList(), " a+/b== ")
        val json = gson.toJson(page)

        assertEquals(JsonParser.parseString("""{"items":[],"next_page_token":" a+/b== "}"""), JsonParser.parseString(json))
        assertEquals(page, gson.fromJson(json, ContextListResponse::class.java))
    }
})
