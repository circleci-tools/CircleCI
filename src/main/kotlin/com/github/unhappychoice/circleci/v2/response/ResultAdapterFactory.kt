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
        val decode: (JsonReader) -> Any = when (type.rawType) {
            PipelineRunResult::class.java -> gson.getAdapter(PipelineRunBody::class.java)::readResult
            EnvironmentVariable::class.java -> JsonReader::readEnvironmentVariable
            ContextEnvironmentVariableUpdateResult::class.java -> JsonReader::readContextUpdate
            else -> return null
        }
        val delegate by lazy { gson.getDelegateAdapter(this, type) }
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T = decode(reader) as T

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}

internal fun JsonReader.readStringOrNull(): String? {
    if (peek() == JsonToken.STRING) return nextString()
    skipValue()
    return null
}
