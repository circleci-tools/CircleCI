package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.SerializedName

data class PipelineConfig(
    @Redacted val source: String,
    @Redacted val compiled: String,
    @SerializedName("setup-config") @Redacted val setupConfig: String?,
    @SerializedName("compiled-setup-config") @Redacted val compiledSetupConfig: String?
) {
    override fun toString() = redactedToString(this)
}
