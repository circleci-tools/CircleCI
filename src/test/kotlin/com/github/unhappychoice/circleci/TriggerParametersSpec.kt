package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.github.unhappychoice.circleci.v2.request.UpdateTriggerRequest
import com.github.unhappychoice.circleci.v2.response.Trigger
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object TriggerParametersSpec : Spek({
    val gson = Gson()
    listOf(
        TriggerNewPipelineRequest::class.java,
        TriggerPipelineRunRequest::class.java,
        UpdateTriggerRequest::class.java,
        Trigger::class.java
    ).forEach { model ->
        val duplicate = """{"replicas":2,"replicas":3}"""
        listOf(duplicate, "[$duplicate]").forEach { deploy ->
            test("${model.simpleName} rejects duplicate keys in $deploy") {
                val error = assertThrows(JsonSyntaxException::class.java) {
                    gson.fromJson("""{"parameters":{"deploy":$deploy}}""", model)
                }
                assertEquals("duplicate key", error.message)
            }
        }

        test("${model.simpleName} replaces an initial null and preserves numeric precision") {
            val values = """"marker":9007199254740993,"ratio":0.123456789012345678901"""
            val json = """{"parameters":{"deploy":[{"marker":null,$values}]}}"""
            val expected = """{"parameters":{"deploy":[{$values}]}}"""
            assertEquals(expected, gson.toJson(gson.fromJson(json, model)))
        }
    }
})
