package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(OrganizationAdapterFactory::class, nullSafe = false)
data class Organization(
    val id: String,
    val name: String,
    val slug: String,
    @SerializedName("vcs_type")
    val vcsType: String,
    @SerializedName("avatar_url")
    val avatarUrl: String? = null
)

internal class OrganizationAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val value = delegate.read(reader) ?: throw JsonParseException("Expected a non-null organization")
                validate(value as Organization)
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(organization: Organization) {
        required("id", organization.id)
        required("name", organization.name)
        required("slug", organization.slug)
        required("vcs_type", organization.vcsType)
    }

    private fun required(field: String, value: String?) {
        if (value == null) throw JsonParseException("Expected a non-null organization field: $field")
    }
}
