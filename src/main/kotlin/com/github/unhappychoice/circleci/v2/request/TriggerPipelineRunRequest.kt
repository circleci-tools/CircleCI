package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.TriggerReferenceDeserializer
import com.github.unhappychoice.circleci.redactedToString
import com.github.unhappychoice.circleci.requireTriggerReference
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(TriggerRequestAdapterFactory::class)
data class TriggerPipelineRunRequest(
    @SerializedName("definition_id") val definitionId: String? = null,
    val config: Ref? = null,
    val checkout: Ref? = null,
    @JsonAdapter(SizeLimitedPipelineParametersAdapterFactory::class)
    @Redacted val parameters: Map<String, Any>? = null
) {
    override fun toString() = redactedToString(this)

    private class RefDeserializer : TriggerReferenceDeserializer<Ref>(::Ref)

    @JsonAdapter(RefDeserializer::class)
    data class Ref(val branch: String? = null, val tag: String? = null) {
        init {
            requireTriggerReference(branch, tag)
        }
    }

    init {
        requireMatchingReferences()
        requirePipelineParameterSizes(parameters)
    }

    internal fun requireMatchingReferences() {
        require(config == null || checkout == null || (config.branch != null) == (checkout.branch != null)) {
            "Config and checkout must use the same reference type"
        }
    }
}
