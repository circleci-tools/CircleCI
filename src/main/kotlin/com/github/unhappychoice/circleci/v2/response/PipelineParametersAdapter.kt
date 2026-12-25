package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StringMapAdapterFactory
import com.google.gson.GsonBuilder
import com.google.gson.JsonSyntaxException
import com.google.gson.ToNumberPolicy
import com.google.gson.TypeAdapter
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.google.gson.stream.MalformedJsonException
import java.io.EOFException

internal class PipelineParametersAdapter : TypeAdapter<Map<String, Any?>>() {
    override fun read(reader: JsonReader): Map<String, Any?> = try {
        delegate.read(reader)
    } catch (error: EOFException) {
        throw JsonSyntaxException(error)
    } catch (error: MalformedJsonException) {
        throw JsonSyntaxException(error)
    } catch (error: IllegalStateException) {
        throw JsonSyntaxException(error)
    }

    override fun write(writer: JsonWriter, value: Map<String, Any?>) = delegate.write(writer, value)

    private companion object {
        val delegate = GsonBuilder().pipelineParametersAdapter(
            object : TypeToken<@JvmSuppressWildcards Map<String, Any?>>() {}
        )
    }
}

internal class NullablePipelineParametersAdapter :
    NullPreservingParametersAdapter<Map<String, Any?>>(PipelineParametersAdapter())

internal open class NullPreservingParametersAdapter<T>(private val delegate: TypeAdapter<T>) : TypeAdapter<T>() {
    override fun read(reader: JsonReader): T = delegate.read(reader)

    override fun write(writer: JsonWriter, value: T) {
        val serializeNulls = writer.serializeNulls
        try {
            writer.serializeNulls = true
            delegate.write(writer, value)
        } finally {
            writer.serializeNulls = serializeNulls
        }
    }
}

internal fun <T> GsonBuilder.pipelineParametersAdapter(type: TypeToken<T>): TypeAdapter<T> =
    setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
        .registerTypeAdapterFactory(StringMapAdapterFactory(checkNestedObjects = true))
        .create()
        .getAdapter(type)
