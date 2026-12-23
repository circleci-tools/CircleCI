package com.github.unhappychoice.circleci.v2.response

import com.google.gson.annotations.SerializedName

data class Component(
    val id: String? = null,
    val name: String? = null,
    @SerializedName("project_id") val projectId: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null,
    val labels: List<ComponentLabel>? = null,
    @SerializedName("release_count") val releaseCount: Int? = null
)

data class ComponentLabel(
    val key: String?,
    val value: String?
)

data class ComponentListResponse(
    val items: List<Component> = emptyList(),
    @SerializedName("next_page_token") val nextPageToken: String? = null
)

data class ComponentVersion(
    val name: String? = null,
    @SerializedName("environment_id") val environmentId: String? = null,
    val namespace: String? = null,
    @SerializedName("is_live") val isLive: Boolean? = null,
    @SerializedName("pipeline_id") val pipelineId: String? = null,
    @SerializedName("workflow_id") val workflowId: String? = null,
    @SerializedName("job_id") val jobId: String? = null,
    @SerializedName("job_number") val jobNumber: Long? = null,
    @SerializedName("last_deployed_at") val lastDeployedAt: String? = null
) {
    val version: String? get() = name
}

data class ComponentVersionListResponse(
    val items: List<ComponentVersion> = emptyList(),
    @SerializedName("next_page_token") val nextPageToken: String? = null
)

data class DeployEnvironment(
    val id: String? = null,
    val name: String? = null,
    @SerializedName("organization_id") val organizationId: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null,
    val description: String? = null,
    val labels: List<DeployEnvironmentLabel>? = null
)

data class DeployEnvironmentLabel(
    val key: String?,
    val value: String?
)

data class DeployEnvironmentListResponse(
    val items: List<DeployEnvironment> = emptyList(),
    @SerializedName("next_page_token") val nextPageToken: String? = null
)
