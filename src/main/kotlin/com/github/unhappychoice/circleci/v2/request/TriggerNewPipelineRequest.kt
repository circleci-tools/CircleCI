package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.github.unhappychoice.circleci.requireTriggerReference
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(TriggerRequestAdapterFactory::class)
data class TriggerNewPipelineRequest(
    val branch: String? = null,
    val tag: String? = null,
    @JsonAdapter(SizeLimitedScalarPipelineParametersAdapterFactory::class)
    @SerializedName("parameters") @Redacted val parameters: Map<String, Any>? = null
) {
    init {
        requireTriggerReference(branch, tag, optional = true)
        requirePipelineParameterSizes(parameters)
        parameters?.let(::requireScalarParameters)
    }

    override fun toString() = redactedToString(this)
}
