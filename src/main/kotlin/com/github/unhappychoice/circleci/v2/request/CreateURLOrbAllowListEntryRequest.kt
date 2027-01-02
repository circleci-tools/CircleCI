package com.github.unhappychoice.circleci.v2.request

import com.google.gson.annotations.JsonAdapter

@JsonAdapter(ScalarRequestAdapterFactory::class)
data class CreateURLOrbAllowListEntryRequest(
    val name: String,
    val prefix: String,
    val auth: String
) {
    init {
        require(auth in urlOrbAuthMethods) { "auth must be one of $urlOrbAuthMethods." }
    }
}

private val urlOrbAuthMethods = setOf("github-oauth", "bitbucket-oauth", "github-app", "none")
