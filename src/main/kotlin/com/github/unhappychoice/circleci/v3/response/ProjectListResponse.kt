package com.github.unhappychoice.circleci.v3.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

data class ProjectListResponse(val data: List<ProjectSummary>, val page: Page) {
    data class ProjectSummary(val id: String, val attributes: Attributes, val references: References)

    @JsonAdapter(ProjectAttributesDeserializer::class, nullSafe = false)
    data class Attributes(val name: String, @SerializedName("is_followed") val isFollowed: Boolean)

    data class References(val org: Organization)

    data class Organization(val id: String, val attributes: OrganizationAttributes)

    data class OrganizationAttributes(val name: String)

    data class Page(val next: String?, val prev: String?)
}

internal class ProjectAttributesDeserializer : JsonDeserializer<ProjectListResponse.Attributes> {
    override fun deserialize(
        json: JsonElement,
        type: Type,
        context: JsonDeserializationContext
    ): ProjectListResponse.Attributes {
        val name = (json as? JsonObject)?.get("name")
        if (name !is JsonPrimitive || !name.isString) {
            throw JsonSyntaxException("Expected a string project name in listing attributes")
        }
        val isFollowed = context.deserialize<Boolean?>(json.asJsonObject.get("is_followed"), Boolean::class.java) ?: false
        return ProjectListResponse.Attributes(name.asString, isFollowed)
    }
}
