package com.github.unhappychoice.circleci.v2.request

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.annotations.JsonAdapter
import java.lang.reflect.Type

data class CreateContextRequest(
    val name: String,
    val owner: Owner
) {
    @JsonAdapter(OwnerDeserializer::class)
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

    private class OwnerDeserializer : JsonDeserializer<Owner> {
        override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): Owner {
            val input = context.deserialize<Input>(json, Input::class.java)
            return Owner(input.id, input.slug, input.type)
        }

        private class Input(val id: String? = null, val slug: String? = null, val type: String? = null)
    }
}
