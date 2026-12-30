package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(DecisionAdapterFactory::class)
data class Decision(
    val status: String,
    @SerializedName("enabled_rules") val enabledRules: List<String>? = null,
    @SerializedName("hard_failures") val hardFailures: List<RuleFailure>? = null,
    @SerializedName("soft_failures") val softFailures: List<RuleFailure>? = null,
    val reason: String? = null
) {
    data class RuleFailure(val rule: String, val reason: String)
}

internal class DecisionAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val value = delegate.read(reader)
                validate(value as Decision)
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(decision: Decision) {
        required("status", decision.status)
        validateFailures("hard_failures", decision.hardFailures)
        validateFailures("soft_failures", decision.softFailures)
    }

    private fun validateFailures(field: String, failures: List<Decision.RuleFailure?>?) {
        failures?.forEachIndexed { index, entry ->
            val failure = required("$field[$index]", entry)
            required("$field[$index].rule", failure.rule)
            required("$field[$index].reason", failure.reason)
        }
    }

    private fun <T : Any> required(field: String, value: T?): T =
        value ?: throw JsonParseException("Expected a non-null decision field: $field")
}
