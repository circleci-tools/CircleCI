package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.SerializedName

data class Policy(
    val name: String? = null,
    @Redacted val content: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("created_by") val createdBy: String? = null
) {
    override fun toString() = redactedToString(this)
}
