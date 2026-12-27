package com.github.unhappychoice.circleci.v2.request

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

/**
 * @property jobs Job IDs selected for the rerun. Each ID must be nonblank.
 * @property fromFailed Reruns from the failed job. When enabled, omit [jobs].
 * @property sparseTree Uses sparse trees to rerun selected jobs. Requires at least one job ID when enabled.
 * @property enableSsh Enables SSH access for the triggering user on the rerun jobs.
 * Requires at least one job ID in [jobs] when enabled.
 */
@JsonAdapter(ValidatedRequestAdapterFactory::class)
data class RerunWorkflowRequest(
    val jobs: List<String>? = null,
    @SerializedName("from_failed") val fromFailed: Boolean? = null,
    @SerializedName("sparse_tree") val sparseTree: Boolean? = null,
    @SerializedName("enable_ssh") val enableSsh: Boolean? = null
) {
    init {
        require(fromFailed != true || jobs == null) { "Omit jobs when fromFailed is enabled." }
        require(enableSsh != true || !jobs.isNullOrEmpty()) { "SSH reruns require at least one job ID." }
        require(sparseTree != true || !jobs.isNullOrEmpty()) { "Sparse tree reruns require at least one job ID." }
        jobs?.forEach { jobId ->
            require(jobId.isNotBlank()) { "Job IDs must not be blank." }
        }
    }

    @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(jobs: List<String>? = null, fromFailed: Boolean? = null, sparseTree: Boolean? = null) :
        this(jobs, fromFailed, sparseTree, enableSsh = null)

    @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        jobs: List<String>? = this.jobs,
        fromFailed: Boolean? = this.fromFailed,
        sparseTree: Boolean? = this.sparseTree
    ): RerunWorkflowRequest = copy(jobs, fromFailed, sparseTree, enableSsh = this.enableSsh)
}
