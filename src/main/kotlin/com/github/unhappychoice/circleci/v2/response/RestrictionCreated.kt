package com.github.unhappychoice.circleci.v2.response

import com.google.gson.annotations.SerializedName

data class RestrictionCreated(
    val id: String? = null,
    @SerializedName("restriction_type") val restrictionType: String? = null,
    @SerializedName("restriction_value") val restrictionValue: String? = null,
    val name: String? = null
)
