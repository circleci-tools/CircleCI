package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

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

data class WorkflowId(
    @SerializedName("workflow_id") val workflowId: String
)
