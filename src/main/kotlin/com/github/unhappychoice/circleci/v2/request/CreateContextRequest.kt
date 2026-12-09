package com.github.unhappychoice.circleci.v2.request

data class CreateContextRequest(
    val name: String,
    val owner: Owner
) {
    data class Owner(
        val id: String? = null,
        val slug: String? = null,
        val type: String? = null
    ) {
        init {
            require((id != null) xor (slug != null)) { "Specify exactly one context owner identifier: id or slug." }
            require(type != "account" || id != null) { "Account context owners require an id." }
        }
    }
}
