package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import com.github.unhappychoice.circleci.v2.request.SizeLimitedPipelineParametersAdapterFactory
import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import java.io.StringWriter
import java.util.concurrent.ConcurrentHashMap

object PipelineParameterSizesSpec : Spek({
    test("pipeline requests allow omitted parameters") {
        assertNull(TriggerNewPipelineRequest().parameters)
        assertNull(ContinuePipelineRequest("key", "version: 2.1").parameters)
        assertNull(TriggerPipelineRunRequest().parameters)
    }

    test("the size-limited parameters adapter writes null without Gson's null-safe wrapper") {
        val type = object : TypeToken<Map<String, Any>?>() {}
        val adapter = SizeLimitedPipelineParametersAdapterFactory().create(Gson(), type)
        assertEquals("null", adapter.toJson(null))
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

        test("$name writes the validated parameters even if the caller replaces a value during encoding") {
            val parameters = ConcurrentHashMap(mapOf("branch" to "main"))
            val request = create(parameters)
            val output = StringWriter()
            val writer = object : JsonWriter(output) {
                private var objects = 0

                override fun beginObject(): JsonWriter {
                    // The parameters object starts after validation and before Gson iterates its entries.
                    if (++objects == 2) parameters["branch"] = "x".repeat(513)
                    return super.beginObject()
                }
            }

            Gson().toJson(request, request.javaClass, writer)
            assertEquals(513, parameters.getValue("branch").length)
            val encoded = JsonParser.parseString(output.toString()).asJsonObject.getAsJsonObject("parameters")
            assertEquals("main", encoded.get("branch").asString)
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
