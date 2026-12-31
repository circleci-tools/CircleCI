package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.TestMetricsAdapterFactory
import com.github.unhappychoice.circleci.v2.response.TestMetricsResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object TestMetricsAdapterSpec : Spek({
    val gson = Gson()

    test("leaves individual test runs to Gson") {
        assertNull(TestMetricsAdapterFactory().create(gson, TypeToken.get(TestMetricsResponse.TestRun::class.java)))
    }

    test("preserves empty lists and zero counters when writing test metrics") {
        val response = TestMetricsResponse(0, emptyList(), 0, emptyList(), 0, 0, emptyList())
        assertEquals(JsonParser.parseString(emptyTestMetrics), gson.toJsonTree(response))
    }
})
