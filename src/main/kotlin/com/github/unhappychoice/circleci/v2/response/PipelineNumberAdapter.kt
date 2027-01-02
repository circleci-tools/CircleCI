package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal class PipelineNumberAdapter : TypeAdapter<Long>() {
    override fun read(reader: JsonReader): Long {
        if (reader.peek() == JsonToken.NUMBER) {
            reader.nextString().toLongOrNull()?.let { return it }
        }
        throw JsonSyntaxException("Expected a signed 64-bit pipeline number at ${reader.path}")
    }

    override fun write(writer: JsonWriter, value: Long) {
        writer.value(value)
    }
}
