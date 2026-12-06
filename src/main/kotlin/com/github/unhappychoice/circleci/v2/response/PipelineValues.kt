package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

data class PipelineValues(
    @Redacted val values: Map<String, Any?>
) {
    override fun toString() = redactedToString(this)
}

internal class PipelineValuesAdapter : TypeAdapter<PipelineValues>() {
    private val parameters = PipelineParametersAdapter()

    override fun read(reader: JsonReader): PipelineValues {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException("Expected a pipeline values object")
        return PipelineValues(parameters.read(reader))
    }

    override fun write(writer: JsonWriter, value: PipelineValues) {
        writer.beginObject()
        writer.name("values")
        parameters.write(writer, value.values)
        writer.endObject()
    }
}
