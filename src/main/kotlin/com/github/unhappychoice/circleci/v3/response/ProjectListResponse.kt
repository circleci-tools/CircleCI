package com.github.unhappychoice.circleci.v3.response

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

data class ProjectListResponse(val data: List<ProjectSummary>, val page: Page) {
    @JsonAdapter(ProjectSummaryAdapterFactory::class, nullSafe = false)
    data class ProjectSummary(val id: String, val attributes: Attributes, val references: References)

    data class Attributes(val name: String, @SerializedName("is_followed") val isFollowed: Boolean)

    data class References(val org: Organization)

    data class Organization(val id: String, val attributes: OrganizationAttributes)

    data class OrganizationAttributes(val name: String)

    data class Page(val next: String?, val prev: String?)
}

internal class ProjectSummaryAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        val elementAdapter = gson.getAdapter(JsonElement::class.java)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val project = elementAdapter.read(reader)
                validateName(project)
                return delegate.fromJsonTree(project)
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validateName(project: JsonElement) {
        val attributes = (project as? JsonObject)?.get("attributes")
        val name = (attributes as? JsonObject)?.get("name")
        if (name !is JsonPrimitive || !name.isString) {
            throw JsonSyntaxException("Expected a string project name in listing attributes")
        }
    }
}
