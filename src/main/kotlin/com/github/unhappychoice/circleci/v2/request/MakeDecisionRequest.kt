package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.github.unhappychoice.circleci.v2.response.PipelineParametersAdapter
import com.google.gson.annotations.JsonAdapter

data class MakeDecisionRequest(
    @Redacted val input: String,
    @JsonAdapter(PipelineParametersAdapter::class) @Redacted val metadata: Map<String, Any>?
) {
    override fun toString() = redactedToString(this)
}
