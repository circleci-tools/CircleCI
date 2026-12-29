package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.v2.response.pipelineParametersAdapter
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class PipelineTriggerParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        gson.newBuilder().pipelineParametersAdapter(type)
}

internal class SizeLimitedPipelineParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        PipelineTriggerParametersAdapterFactory().create(gson, type).validateOnWrite()
}

internal class SizeLimitedScalarPipelineParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        ScalarPipelineParametersAdapterFactory().create(gson, type).validateOnWrite()
}

// Gson can bypass constructors, and callers can mutate a map after construction.
private fun <T> TypeAdapter<T>.validateOnWrite(): TypeAdapter<T> = object : TypeAdapter<T>() {
    override fun read(reader: JsonReader): T = this@validateOnWrite.read(reader)

    @Suppress("UNCHECKED_CAST")
    override fun write(writer: JsonWriter, value: T) {
        val snapshot = (value as Map<String, Any>?)?.let(::LinkedHashMap)
        requirePipelineParameterSizes(snapshot)
        this@validateOnWrite.write(writer, snapshot as T)
    }
}
