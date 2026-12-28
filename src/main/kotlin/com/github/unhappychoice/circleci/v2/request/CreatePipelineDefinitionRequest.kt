package com.github.unhappychoice.circleci.v2.request

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

data class CreatePipelineDefinitionRequest(
    val name: String,
    @SerializedName("config_source") val configSource: ConfigSource,
    @SerializedName("checkout_source") val checkoutSource: CheckoutSource,
    val description: String? = null
) {
    @JsonAdapter(ScalarRequestAdapterFactory::class)
    data class ConfigSource(
        val provider: String,
        @SerializedName("file_path") val filePath: String,
        val repo: PipelineDefinitionRepository? = null
    ) {
        init {
            when (provider) {
                "github_app", "github_server" -> require(repo != null) { "A repository is required for $provider config sources." }
                "circleci" -> require(repo == null) { "A repository is not allowed for circleci config sources." }
            }
        }
    }

    data class CheckoutSource(val provider: String, val repo: PipelineDefinitionRepository)
}
