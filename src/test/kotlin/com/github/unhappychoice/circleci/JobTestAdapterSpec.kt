package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.JobTestAdapterFactory
import com.github.unhappychoice.circleci.v2.response.TestsResponse
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object JobTestAdapterSpec : Spek({
    val gson = Gson()

    test("leaves the enclosing test page to Gson") {
        assertNull(JobTestAdapterFactory().create(gson, TypeToken.get(TestsResponse::class.java)))
    }

    test("skips unknown nested fields and continues reading the job test") {
        val json = """
            {
              "name":"example","extra":{"items":[{"name":"ignored","run_time":42}]},
              "source":"junit","run_time":1.25,"file":"Example.kt",
              "result":"failed","classname":"Example","message":"failure"
            }
        """
        val expected = TestsResponse.Test("failure", "junit", 1.25, "Example.kt", "failed", "example", "Example")
        assertEquals(expected, gson.fromJson(json, TestsResponse.Test::class.java))
    }
})
