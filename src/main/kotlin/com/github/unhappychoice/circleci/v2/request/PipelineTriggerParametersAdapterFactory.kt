package com.github.unhappychoice.circleci.v2.request

import com.google.gson.Gson
import com.google.gson.ToNumberPolicy
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class PipelineTriggerParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        gson.newBuilder()
            .setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
            .create()
            .getAdapter(type).validateOnWrite()
}

internal class PipelineContinuationParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        gson.getAdapter(type).validateOnWrite()
}

// Gson can bypass constructors, and callers can mutate a map after construction.
private fun <T> TypeAdapter<T>.validateOnWrite(): TypeAdapter<T> = object : TypeAdapter<T>() {
    override fun read(reader: JsonReader): T = this@validateOnWrite.read(reader)

    override fun write(writer: JsonWriter, value: T) {
        @Suppress("UNCHECKED_CAST")
        requirePipelineParameterSizes(value as Map<String, Any>?)
        this@validateOnWrite.write(writer, value)
    }
}
