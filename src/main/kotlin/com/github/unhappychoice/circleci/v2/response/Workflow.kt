package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

private const val WORKFLOW_ID = "workflow_id"

data class Workflow(
    @JsonAdapter(StrictStringAdapter::class) val id: String,
    val name: String,
    @SerializedName("project_slug") val projectSlug: String,
    @JsonAdapter(StrictStringAdapter::class) val status: String,
    @SerializedName("created_at") val createdAt: String,
    @SerializedName("stopped_at") val stoppedAt: String?,
    @SerializedName("pipeline_id") val pipelineId: String?,
    @SerializedName("pipeline_number") val pipelineNumber: Long?,
    @SerializedName("started_by") val startedBy: String,
    @SerializedName("canceled_by") val canceledBy: String?,
    @SerializedName("errored_by") val erroredBy: String?,
    val tag: String?,
    @SerializedName("auto_rerun_number") val autoRerunNumber: Long? = null,
    @SerializedName("max_auto_reruns") val maxAutoReruns: Long? = null
)

@JsonAdapter(ResultAdapterFactory::class, nullSafe = false)
data class WorkflowId(
    @SerializedName(WORKFLOW_ID) val workflowId: String
)

internal fun JsonReader.readWorkflowId(): WorkflowId {
    if (peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException("Expected a workflow rerun object")
    var id: String? = null
    beginObject()
    while (hasNext()) {
        when (nextName()) {
            WORKFLOW_ID -> id = readStringOrNull()
            else -> skipValue()
        }
    }
    endObject()
    if (id.isNullOrBlank()) throw JsonSyntaxException("Expected a nonblank string workflow ID")
    return WorkflowId(id)
}

internal fun JsonWriter.writeWorkflowId(id: WorkflowId?) {
    if (id == null) {
        nullValue()
        return
    }
    beginObject().name(WORKFLOW_ID).value(id.workflowId).endObject()
}
