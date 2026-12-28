package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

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

@JsonAdapter(WorkflowIdDeserializer::class, nullSafe = false)
data class WorkflowId(
    @SerializedName("workflow_id") val workflowId: String
)

internal class WorkflowIdDeserializer : JsonDeserializer<WorkflowId> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): WorkflowId {
        val id = (json as? JsonObject)?.get("workflow_id")
        if (id !is JsonPrimitive || !id.isString || id.asString.isBlank()) {
            throw JsonSyntaxException("Expected a nonblank string workflow ID")
        }
        return WorkflowId(id.asString)
    }
}
