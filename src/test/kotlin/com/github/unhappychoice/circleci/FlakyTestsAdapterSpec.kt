package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.FlakyTests
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object FlakyTestsAdapterSpec : Spek({
    test("round-trips flaky-test results without unsafe allocation") {
        val gson = GsonBuilder().disableJdkUnsafe().create()
        val response = JsonParser.parseString(
            """
            {
                "flaky-tests": [{
                    "workflow-created-at": "2024-01-01T00:00:00Z",
                    "pipeline-number": 7,
                    "workflow-name": "build",
                    "test-name": "example",
                    "job-name": "test",
                    "job-number": 9,
                    "times-flaked": 0,
                    "source": "junit"
                }],
                "total-flaky-tests": 1
            }
            """.trimIndent()
        )

        val result = gson.fromJson(response, FlakyTests::class.java)

        assertEquals(response, gson.toJsonTree(result))
    }
})
