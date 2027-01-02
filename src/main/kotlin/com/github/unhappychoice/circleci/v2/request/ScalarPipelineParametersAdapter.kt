package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.LosslessParametersAdapterFactory
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class ScalarPipelineParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = LosslessParametersAdapterFactory().create(gson, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T =
                delegate.read(reader).also { requireScalarParameters(it as Map<*, *>) }

            override fun write(writer: JsonWriter, value: T) {
                requireScalarParameters(value as Map<*, *>)
                delegate.write(writer, value)
            }
        }
    }
}

internal fun requireScalarParameters(parameters: Map<*, *>) {
    require(parameters.values.all { value ->
        value is String || value is Boolean || (value is Number && integer.matches(value.toString()))
    }) { "Pipeline parameters must be strings, booleans, or integers." }
}

// Check the original JSON number without rounding Gson's lazily parsed integers.
private val integer = Regex("-?(0|[1-9][0-9]*)")
