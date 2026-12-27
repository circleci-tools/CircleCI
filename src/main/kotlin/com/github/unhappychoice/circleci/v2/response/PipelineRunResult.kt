package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(ResultAdapterFactory::class)
sealed class PipelineRunResult {
    @JsonAdapter(ResultAdapterFactory::class)
    data class Created(
        val id: String,
        val number: Long? = null,
        val state: String? = null,
        val createdAt: String? = null
    ) : PipelineRunResult()

    @JsonAdapter(ResultAdapterFactory::class)
    data class Skipped(val message: String) : PipelineRunResult()
}

internal fun TypeAdapter<PipelineRunBody>.readResult(reader: JsonReader): PipelineRunResult {
    val body = read(reader)
    return body.id?.let { PipelineRunResult.Created(it, body.number, body.state, body.createdAt) }
        ?: body.message?.let { PipelineRunResult.Skipped(it) }
        ?: throw JsonParseException("Expected a pipeline ID or skip message")
}

internal class PipelineRunBody {
    @JsonAdapter(OutcomeStringAdapter::class) var id: String? = null
    @JsonAdapter(OutcomeStringAdapter::class) var message: String? = null
    @JsonAdapter(PipelineNumberAdapter::class) var number: Long? = null
    var state: String? = null
    @SerializedName("created_at") var createdAt: String? = null
}

internal fun JsonWriter.writePipelineRun(result: PipelineRunResult) {
    beginObject()
    when (result) {
        is PipelineRunResult.Created -> {
            name("id").value(result.id)
            name("number").value(result.number)
            name("state").value(result.state)
            name("created_at").value(result.createdAt)
        }
        is PipelineRunResult.Skipped -> name("message").value(result.message)
    }
    endObject()
}

private class OutcomeStringAdapter : TypeAdapter<String>() {
    override fun read(reader: JsonReader): String? = reader.readStringOrNull()?.takeIf { it.isNotBlank() }

    override fun write(writer: JsonWriter, value: String) {
        writer.value(value)
    }
}
