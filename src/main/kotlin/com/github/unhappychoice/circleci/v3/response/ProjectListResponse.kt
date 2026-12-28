package com.github.unhappychoice.circleci.v3.response

import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken

@JsonAdapter(ListResponseAdapterFactory::class)
data class ProjectListResponse(val data: List<ProjectSummary>, val page: Page) {
    @JsonAdapter(ResponseAdapterFactory::class, nullSafe = false)
    data class ProjectSummary(val id: String, val attributes: Attributes, val references: References)

    data class Attributes(val name: String, @SerializedName("is_followed") val isFollowed: Boolean)

    data class References(val org: Organization)

    data class Organization(val id: String, val attributes: OrganizationAttributes)

    data class OrganizationAttributes(val name: String)

    data class Page(val next: String?, val prev: String?)
}

private const val FOLLOW_ERROR = "Expected a boolean is_followed in project listing attributes"
private const val NAME_ERROR = "Expected a string project name in listing attributes"

internal fun TypeAdapter<ProjectListResponse.References>.readProject(reader: JsonReader): ProjectListResponse.ProjectSummary {
    var id: String? = null
    var attributes: ProjectListResponse.Attributes? = null
    var references: ProjectListResponse.References? = null
    reader.readObject("Expected a project object") { field ->
        when (field) {
            "id" -> id = reader.nextString()
            "attributes" -> attributes = reader.readProjectAttributes()
            "references" -> references = read(reader)
            else -> reader.skipValue()
        }
    }
    return ProjectListResponse.ProjectSummary(
        id ?: throw JsonSyntaxException("Expected a project ID"),
        attributes ?: throw JsonSyntaxException(FOLLOW_ERROR),
        references ?: throw JsonSyntaxException("Expected project references")
    )
}

private fun JsonReader.readProjectAttributes(): ProjectListResponse.Attributes {
    var name: String? = null
    var followed: Boolean? = null
    readObject(FOLLOW_ERROR) { field ->
        when (field) {
            "name" -> {
                if (peek() != JsonToken.STRING) throw JsonSyntaxException(NAME_ERROR)
                name = nextString()
            }
            "is_followed" -> {
                if (peek() != JsonToken.BOOLEAN) throw JsonSyntaxException(FOLLOW_ERROR)
                followed = nextBoolean()
            }
            else -> skipValue()
        }
    }
    return ProjectListResponse.Attributes(
        name ?: throw JsonSyntaxException(NAME_ERROR),
        followed ?: throw JsonSyntaxException(FOLLOW_ERROR)
    )
}
