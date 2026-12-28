package com.github.unhappychoice.circleci.v2.request

import com.google.gson.annotations.JsonAdapter

@JsonAdapter(ScalarRequestAdapterFactory::class)
data class PatchClaimsRequest(
    val audience: List<String>? = null,
    val ttl: String? = null
) {
    init {
        require(ttl == null || ttlPattern.matches(ttl)) {
            "TTL must contain 1 to 7 integer values, each followed by ms, s, m, h, d, or w."
        }
    }
}

private val ttlPattern = Regex("([0-9]+(ms|s|m|h|d|w)){1,7}")
