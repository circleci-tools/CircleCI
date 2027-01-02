package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal class ResultAdapterFactory : TypeAdapterFactory {
    @Suppress("UNCHECKED_CAST")
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val rawType = type.rawType
        val adapter = when {
            rawType == TriggerNewPipelineResponse::class.java -> type.adapter(
                gson.getAdapter(PipelineRunBody::class.java)::readCreation,
                JsonWriter::writeCreation
            )
            PipelineRunResult::class.java.isAssignableFrom(rawType) -> type.adapter(
                gson.getAdapter(PipelineRunBody::class.java)::readResult,
                JsonWriter::writePipelineRun
            )
            rawType == EnvironmentVariable::class.java ->
                type.adapter(JsonReader::readEnvironmentVariable, JsonWriter::writeEnvironmentVariable)
            ContextEnvironmentVariableUpdateResult::class.java.isAssignableFrom(rawType) ->
                type.adapter(JsonReader::readContextUpdate, JsonWriter::writeContextUpdate)
            else -> return null
        }
        return adapter as TypeAdapter<T>
    }

    private fun <T> TypeToken<*>.adapter(
        decode: (JsonReader) -> (T & Any),
        encode: (JsonWriter, T) -> Unit
    ): TypeAdapter<T> = object : TypeAdapter<T>() {
        override fun read(reader: JsonReader): T = decode(reader).also { result ->
            if (!rawType.isInstance(result)) {
                throw JsonParseException("Expected ${rawType.simpleName} but received ${result.javaClass.simpleName}")
            }
        }

        override fun write(writer: JsonWriter, value: T) = encode(writer, value)
    }
}

internal fun JsonReader.readStringOrNull(): String? {
    if (peek() == JsonToken.STRING) return nextString()
    skipValue()
    return null
}
