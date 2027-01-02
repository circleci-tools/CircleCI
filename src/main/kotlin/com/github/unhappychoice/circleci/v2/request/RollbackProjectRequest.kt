package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.LosslessParametersAdapterFactory
import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

data class RollbackProjectRequest(
    @SerializedName("environment_name") val environmentName: String,
    @SerializedName("component_name") val componentName: String,
    @SerializedName("current_version") val currentVersion: String,
    @SerializedName("target_version") val targetVersion: String,
    val reason: String? = null,
    val namespace: String? = null,
    @JsonAdapter(LosslessParametersAdapterFactory::class)
    @Redacted val parameters: Map<String, Any>? = null
) {
    override fun toString() = redactedToString(this)
}
