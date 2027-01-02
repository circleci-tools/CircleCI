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

@JsonAdapter(ListResponseAdapterFactory::class)
data class ProjectListResponse(val data: List<ProjectSummary>, val page: Page) {
    @JsonAdapter(ProjectSummaryDeserializer::class, nullSafe = false)
    data class ProjectSummary(val id: String, val attributes: Attributes, val references: References)

    data class Attributes(val name: String, @SerializedName("is_followed") val isFollowed: Boolean)

    data class References(val org: Organization)

    data class Organization(val id: String, val attributes: OrganizationAttributes)

    data class OrganizationAttributes(val name: String)

    data class Page(val next: String?, val prev: String?)
}

internal class ProjectSummaryDeserializer : JsonDeserializer<ProjectListResponse.ProjectSummary> {
    override fun deserialize(
        json: JsonElement,
        type: Type,
        context: JsonDeserializationContext
    ): ProjectListResponse.ProjectSummary {
        val project = json as? JsonObject ?: throw JsonSyntaxException("Expected a project object")
        val attributes = project.get("attributes") as? JsonObject
        val isFollowed = attributes?.get("is_followed")
        if (isFollowed !is JsonPrimitive || !isFollowed.isBoolean) {
            throw JsonSyntaxException("Expected a boolean is_followed in project listing attributes")
        }
        val name = attributes.get("name")
        if (name !is JsonPrimitive || !name.isString) {
            throw JsonSyntaxException("Expected a string project name in listing attributes")
        }
        return ProjectListResponse.ProjectSummary(
            context.deserialize<String>(project.get("id"), String::class.java)
                ?: throw JsonSyntaxException("Expected a project ID"),
            context.deserialize(attributes, ProjectListResponse.Attributes::class.java),
            ProjectListResponse.References(organization(project))
        )
    }

    private fun organization(project: JsonObject): ProjectListResponse.Organization {
        val references = project.get("references") as? JsonObject
            ?: throw JsonSyntaxException("Expected an object at project.references")
        val org = references.get("org") as? JsonObject
            ?: throw JsonSyntaxException("Expected an object at project.references.org")
        val id = org.get("id").requiredString("references.org.id")
        val attributes = org.get("attributes") as? JsonObject
            ?: throw JsonSyntaxException("Expected an object at project.references.org.attributes")
        val name = attributes.get("name").requiredString("references.org.attributes.name")
        return ProjectListResponse.Organization(id, ProjectListResponse.OrganizationAttributes(name))
    }

    private fun JsonElement?.requiredString(path: String): String =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.asString
            ?: throw JsonSyntaxException("Expected a string at project.$path")
}
