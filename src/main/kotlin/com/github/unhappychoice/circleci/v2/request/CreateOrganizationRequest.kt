package com.github.unhappychoice.circleci.v2.request

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(ScalarRequestAdapterFactory::class)
data class CreateOrganizationRequest(
    val name: String,
    @SerializedName("vcs_type") val vcsType: String
) {
    init {
        require(vcsType in organizationVcsTypes) { "vcs_type must be one of $organizationVcsTypes." }
    }
}

private val organizationVcsTypes = setOf("github", "bitbucket", "circleci")
