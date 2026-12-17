package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader

@JsonAdapter(ResultAdapterFactory::class)
sealed class PipelineRunResult {
    data class Created(
        val id: String,
        val number: Long? = null,
        val state: String? = null,
        val createdAt: String? = null
    ) : PipelineRunResult()

    data class Skipped(val message: String) : PipelineRunResult()
}

internal fun TypeAdapter<PipelineRunBody>.readResult(reader: JsonReader): PipelineRunResult {
    val body = read(reader)
    return body.id?.let { PipelineRunResult.Created(it, body.number, body.state, body.createdAt) }
        ?: body.message?.let { PipelineRunResult.Skipped(it) }
        ?: throw JsonParseException("Expected a pipeline ID or skip message")
}

internal class PipelineRunBody {
    var id: String? = null
    var message: String? = null
    var number: Long? = null
    var state: String? = null
    @SerializedName("created_at") var createdAt: String? = null
}
