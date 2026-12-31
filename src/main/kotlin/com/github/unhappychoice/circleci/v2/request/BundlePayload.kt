package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString

data class BundlePayload(
    @Redacted val policies: Map<String, String>
) {
    override fun toString() = redactedToString(this)
}
