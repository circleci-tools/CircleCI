package com.github.unhappychoice.circleci

import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal class StrictStringAdapter : TypeAdapter<String>() {
    override fun read(reader: JsonReader): String {
        if (reader.peek() != JsonToken.STRING) {
            throw JsonSyntaxException("Expected a string at ${reader.path}")
        }
        return reader.nextString()
    }

    override fun write(writer: JsonWriter, value: String) {
        writer.value(value)
    }
}
