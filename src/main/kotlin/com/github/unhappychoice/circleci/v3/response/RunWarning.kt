package com.github.unhappychoice.circleci.v3.response

data class RunWarning(
    val type: String,
    val message: String,
    val description: String? = null,
    val url: String? = null
)
