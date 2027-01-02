package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonArray
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(URLOrbAllowListEntryListDeserializer::class, nullSafe = false)
data class URLOrbAllowListEntryList(
    val items: List<URLOrbAllowListEntry>,
    @SerializedName("next_page_token")
    val nextPageToken: String?
)

internal class URLOrbAllowListEntryListDeserializer : JsonDeserializer<URLOrbAllowListEntryList> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): URLOrbAllowListEntryList {
        val page = json as? JsonObject ?: throw JsonSyntaxException("Expected a URL Orb allow-list page")
        val items = page.get("items") as? JsonArray ?: throw JsonSyntaxException("Expected an items array")
        val token = when (page.get("next_page_token")) {
            null, JsonNull.INSTANCE -> null
            else -> page.requireString("next_page_token")
        }
        return URLOrbAllowListEntryList(items.map(::decodeEntry), token)
    }

    private fun decodeEntry(json: JsonElement): URLOrbAllowListEntry {
        val entry = json as? JsonObject ?: throw JsonSyntaxException("Expected a URL Orb allow-list entry")
        return URLOrbAllowListEntry(
            id = entry.requireString("id"),
            name = entry.requireString("name"),
            prefix = entry.requireString("prefix"),
            auth = entry.requireString("auth")
        )
    }

    private fun JsonObject.requireString(field: String): String {
        val value = get(field)
        if (value !is JsonPrimitive || !value.isString) throw JsonSyntaxException("Expected a string for $field")
        return value.asString
    }
}
