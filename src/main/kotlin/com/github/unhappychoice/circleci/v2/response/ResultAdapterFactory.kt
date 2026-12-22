package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal class ResultAdapterFactory : TypeAdapterFactory {
    @Suppress("UNCHECKED_CAST")
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val adapter = when (type.rawType) {
            PipelineRunResult::class.java -> adapter(
                gson.getAdapter(PipelineRunBody::class.java)::readResult,
                JsonWriter::writePipelineRun
            )
            EnvironmentVariable::class.java ->
                adapter(JsonReader::readEnvironmentVariable, JsonWriter::writeEnvironmentVariable)
            ContextEnvironmentVariableUpdateResult::class.java ->
                adapter(JsonReader::readContextUpdate, JsonWriter::writeContextUpdate)
            else -> return null
        }
        return adapter as TypeAdapter<T>
    }

    private fun <T> adapter(
        decode: (JsonReader) -> T,
        encode: (JsonWriter, T) -> Unit
    ): TypeAdapter<T> = object : TypeAdapter<T>() {
        override fun read(reader: JsonReader): T = decode(reader)

        override fun write(writer: JsonWriter, value: T) = encode(writer, value)
    }
}

internal fun JsonReader.readStringOrNull(): String? {
    if (peek() == JsonToken.STRING) return nextString()
    skipValue()
    return null
}
