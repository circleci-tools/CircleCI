package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(ArtifactDeserializer::class, nullSafe = false)
data class Artifact(
    @Redacted val url: String,
    val path: String,
    @SerializedName("node_index") val nodeIndex: Int
) {
    override fun toString() = redactedToString(this)

    data class ArtifactListResponse(
        val items: List<Artifact>,
        @SerializedName("next_page_token") val nextPageToken: String?
    )
}

internal class ArtifactDeserializer : JsonDeserializer<Artifact> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): Artifact {
        val item = json as? JsonObject ?: throw JsonParseException("Expected an artifact object")
        fun required(field: String) = item.get(field)?.takeUnless { it.isJsonNull }
            ?: throw JsonParseException("Expected a non-null artifact field: $field")

        return Artifact(
            context.deserialize(required("url"), String::class.java),
            context.deserialize(required("path"), String::class.java),
            context.deserialize(required("node_index"), Int::class.java)
        )
    }
}
