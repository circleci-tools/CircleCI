package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString

data class MakeDecisionRequest(
    @Redacted val input: String,
    @Redacted val metadata: Map<String, Any>?
) {
    override fun toString() = redactedToString(this)
}
