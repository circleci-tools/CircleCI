package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.TestMetadata
import com.github.unhappychoice.circleci.v1.response.TestMetadataResponse
import com.github.unhappychoice.circleci.v1.response.TestMetadataResponseAdapterFactory
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object TestMetadataResponseAdapterSpec : Spek({
    val gson = Gson()

    test("leaves individual test metadata entries to Gson") {
        assertNull(TestMetadataResponseAdapterFactory().create(gson, TypeToken.get(TestMetadata::class.java)))
    }

    test("round-trips a test metadata response with optional fields omitted") {
        val entry = TestMetadata(null, null, null, 0.5, null, "example", null)
        val response = TestMetadataResponse(listOf(entry))
        val json = gson.toJson(response)

        assertEquals(JsonParser.parseString("""{"tests":[{"name":"example","run_time":0.5}]}"""), JsonParser.parseString(json))
        assertEquals(response, gson.fromJson(json, TestMetadataResponse::class.java))
    }
})
