package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object PipelineParameterSizesSpec : Spek({
    test("pipeline requests allow omitted parameters") {
        assertNull(TriggerNewPipelineRequest().parameters)
        assertNull(ContinuePipelineRequest("key", "version: 2.1").parameters)
        assertNull(TriggerPipelineRunRequest().parameters)
    }

    test("continuation validates decoded parameters before serialization") {
        val gson = Gson()
        val json = """{"continuation-key":"key","configuration":"version: 2.1","parameters":{"key":"${"x".repeat(513)}"}}"""
        val request = gson.fromJson(json, ContinuePipelineRequest::class.java)
        assertThrows(IllegalArgumentException::class.java) { gson.toJson(request) }
    }

    val requests = mapOf<String, (Map<String, Any>) -> Any>(
        "TriggerNewPipelineRequest" to { TriggerNewPipelineRequest(parameters = it) },
        "ContinuePipelineRequest" to { ContinuePipelineRequest("key", "version: 2.1", it) },
        "TriggerPipelineRunRequest" to { TriggerPipelineRunRequest(parameters = it) }
    )

    requests.forEach { (name, create) ->
        test("$name accepts 100 entries, 128-character keys and 512-character strings") {
            val parameters = (1..99).associate { "p$it" to true }
            create(parameters + ("k".repeat(128) to "x".repeat(512)))
        }

        test("$name counts supplementary Unicode characters once") {
            create(mapOf("🚀".repeat(128) to "🚀".repeat(512)))
        }

        test("$name rejects parameters that exceed the limit after construction") {
            val parameters = mutableMapOf("key" to "value")
            val request = create(parameters)
            parameters["key"] = "x".repeat(513)
            assertThrows(IllegalArgumentException::class.java) { Gson().toJson(request) }
        }

        val oversized = mapOf(
            "101 entries" to (1..101).associate { "private-key$it" to "private-value" },
            "a 129-character key" to mapOf("private-key".padEnd(129, 'k') to "private-value"),
            "a 513-character string" to mapOf("private-key" to "private-value".padEnd(513, 'x'))
        )
        oversized.forEach { (description, parameters) ->
            test("$name rejects $description without exposing parameter contents") {
                val error = assertThrows(IllegalArgumentException::class.java) { create(parameters) }
                assertFalse(error.message.orEmpty().contains("private-key"))
                assertFalse(error.message.orEmpty().contains("private-value"))
            }
        }
    }
})
