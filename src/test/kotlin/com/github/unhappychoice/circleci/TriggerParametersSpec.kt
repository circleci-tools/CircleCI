package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.github.unhappychoice.circleci.v2.request.UpdateTriggerRequest
import com.github.unhappychoice.circleci.v2.response.DecisionLog
import com.github.unhappychoice.circleci.v2.response.Pipeline
import com.github.unhappychoice.circleci.v2.response.Trigger
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object TriggerParametersSpec : Spek({
    val gson = Gson()
    val nullableModels = mapOf(
        DecisionLog::class.java to "metadata",
        UpdateTriggerRequest::class.java to "parameters",
        Trigger::class.java to "parameters",
        Pipeline::class.java to "trigger_parameters"
    )

    fun parametersJson(model: Class<*>, fields: String) =
        if (model == Pipeline::class.java) requiredPipelineJson("$fields,") else "{$fields}"

    nullableModels.forEach { (model, field) ->
        test("${model.simpleName} preserves explicit nulls and omits absent fields") {
            val json = parametersJson(model, """"$field":{"marker":null,"deploy":{"region":null}}""")
            val decoded = gson.fromJson(json, model)
            assertEquals(JsonParser.parseString(json), JsonParser.parseString(gson.toJson(decoded)))
        }
    }

    val models = nullableModels + mapOf(
        TriggerNewPipelineRequest::class.java to "parameters",
        TriggerPipelineRunRequest::class.java to "parameters"
    )
    models.forEach { (model, field) ->
        val duplicate = """{"replicas":2,"replicas":3}"""
        mapOf("an object" to duplicate, "an array" to "[$duplicate]").forEach { (location, value) ->
            test("${model.simpleName} rejects duplicate keys in $location") {
                val json = parametersJson(model, """"$field":{"deploy":$value}""")
                val error = assertThrows(JsonSyntaxException::class.java) { gson.fromJson(json, model) }
                assertEquals("duplicate key", error.message)
            }
        }

        if (model == TriggerNewPipelineRequest::class.java) {
            test("TriggerNewPipelineRequest rejects nested parameters after replacing null") {
                val json = """{"parameters":{"deploy":[{"marker":null,"marker":9007199254740993}]}}"""
                assertThrows(IllegalArgumentException::class.java) { gson.fromJson(json, model) }
            }
            return@forEach
        }

        test("${model.simpleName} allows replacing null and preserves nested number precision") {
            val numbers = """"marker":9007199254740993,"threshold":0.1234567890123456789"""
            val json = parametersJson(model, """"$field":{"deploy":[{"marker":null,$numbers}]}""")
            val decoded = gson.fromJson(json, model)
            val parameters = gson.toJsonTree(decoded).asJsonObject.get(field)
            assertEquals("""{"deploy":[{$numbers}]}""", parameters.toString())
        }
    }
})
