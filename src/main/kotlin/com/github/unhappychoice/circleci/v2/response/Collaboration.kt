package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(CollaborationDeserializer::class, nullSafe = false)
data class Collaboration(
    val id: String?,
    @SerializedName("vcs-type") val vcsType: String,
    val name: String,
    @SerializedName("avatar_url") val avatarUrl: String,
    val slug: String
)

internal class CollaborationDeserializer : JsonDeserializer<Collaboration> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): Collaboration {
        val entry = json as? JsonObject ?: throw JsonSyntaxException("Expected a collaboration object")
        return Collaboration(
            id = context.deserialize(entry.get("id"), String::class.java),
            vcsType = entry.requiredString("vcs-type"),
            name = entry.requiredString("name"),
            avatarUrl = entry.requiredString("avatar_url"),
            slug = entry.requiredString("slug")
        )
    }

    private fun JsonObject.requiredString(field: String): String {
        val value = get(field) as? JsonPrimitive
        if (value == null || !value.isString) throw JsonSyntaxException("Expected a string $field in collaboration")
        return value.asString
    }
}
