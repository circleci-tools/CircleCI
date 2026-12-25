package com.github.unhappychoice.circleci.v3.request

import com.github.unhappychoice.circleci.TriggerReferenceDeserializer
import com.github.unhappychoice.circleci.requireTriggerReference
import com.github.unhappychoice.circleci.v2.request.PipelineTriggerParametersAdapterFactory
import com.google.gson.annotations.JsonAdapter

/** CircleCI enforces matching ref types when config and checkout use the same repository. */
class TriggerRunRequest(
    pipelineId: String,
    config: Ref? = null,
    checkout: Ref? = null,
    parameters: Map<String, Any>? = null
) {
    @JsonAdapter(RefDeserializer::class)
    data class Ref(val branch: String? = null, val tag: String? = null) {
        init {
            requireTriggerReference(branch, tag)
        }
    }

    private val data = Data(Attributes(config, checkout, parameters), References(Pipeline(pipelineId)))

    private data class Data(val attributes: Attributes, val references: References)
    private data class Attributes(
        private val config: Ref?,
        private val checkout: Ref?,
        @JsonAdapter(PipelineTriggerParametersAdapterFactory::class)
        private val parameters: Map<String, Any>?
    )
    private data class References(val pipeline: Pipeline)
    private data class Pipeline(val id: String)

    private class RefDeserializer : TriggerReferenceDeserializer<Ref>(::Ref)
}
