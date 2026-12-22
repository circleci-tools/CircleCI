package com.github.unhappychoice.circleci.v2.response

import com.google.gson.annotations.SerializedName

data class ContextRestriction(
    val id: String? = null,
    @SerializedName("context_id") val contextId: String? = null,
    @SerializedName("restriction_type") val restrictionType: String? = null,
    @SerializedName("restriction_value") val restrictionValue: String? = null,
    val name: String? = null
)
