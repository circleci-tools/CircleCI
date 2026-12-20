package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.v2.response.PipelineParametersAdapter
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class ScalarPipelineParametersAdapter : TypeAdapter<Map<String, Any?>>() {
    private val delegate = PipelineParametersAdapter()

    override fun read(reader: JsonReader): Map<String, Any?> =
        delegate.read(reader).also(::requireScalarParameters)

    override fun write(writer: JsonWriter, value: Map<String, Any?>) {
        requireScalarParameters(value)
        delegate.write(writer, value)
    }
}

internal fun requireScalarParameters(parameters: Map<String, Any?>) {
    require(parameters.values.all { value ->
        value is String || value is Boolean || (value is Number && integer.matches(value.toString()))
    }) { "Pipeline parameters must be strings, booleans, or integers." }
}

// Check the original JSON number without rounding Gson's lazily parsed integers.
private val integer = Regex("-?(0|[1-9][0-9]*)")
