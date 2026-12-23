package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

data class TriggerNewPipelineRequest(
    val branch: String? = null,
    val tag: String? = null,
    @JsonAdapter(SizeLimitedScalarPipelineParametersAdapterFactory::class)
    @SerializedName("parameters") @Redacted val parameters: Map<String, Any>? = null
) {
    init {
        require(branch == null || tag == null) { "Specify at most one of branch or tag" }
        requirePipelineParameterSizes(parameters)
        parameters?.let(::requireScalarParameters)
    }

    override fun toString() = redactedToString(this)
}
