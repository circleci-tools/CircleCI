package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

data class DecisionLog(
    val id: String?,
    @SerializedName("created_at") val createdAt: String?,
    val decision: Decision?,
    @Redacted @JsonAdapter(NullablePipelineParametersAdapter::class) val metadata: Map<String, Any?>?,
    @Redacted val policies: Map<String, String>?,
    @SerializedName("time_taken_ms") val timeTakenMs: Long?
) {
    override fun toString() = redactedToString(this)
}
