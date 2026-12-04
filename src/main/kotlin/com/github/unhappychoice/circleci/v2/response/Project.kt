package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(ProjectAdapterFactory::class)
data class Project(
    val slug: String,
    val name: String,
    val id: String,
    @SerializedName("organization_name")
    val organizationName: String,
    @SerializedName("organization_slug")
    val organizationSlug: String,
    @SerializedName("organization_id")
    val organizationId: String,
    @SerializedName("vcs_info")
    val vcsInfo: VcsInfo
) {
    data class VcsInfo(
        @SerializedName("vcs_url")
        val vcsUrl: String,
        val provider: String,
        @SerializedName("default_branch")
        val defaultBranch: String
    )
}

data class ProjectEnvironmentVariable @JvmOverloads constructor(
    val name: String,
    @Redacted val value: String,
    @SerializedName("created-at") val createdAt: String? = null
) {
    @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(name: String = this.name, value: String = this.value): ProjectEnvironmentVariable =
        copy(name, value, createdAt)

    override fun toString() = redactedToString(this)
}

data class ProjectEnvironmentVariableListResponse(
    val items: List<ProjectEnvironmentVariable>,
    @SerializedName("next_page_token") val nextPageToken: String?
)

internal class ProjectAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val value = delegate.read(reader)
                val project = value as Project
                if (listOf<Any?>(project.id, project.slug, project.vcsInfo).any { it == null }) {
                    throw JsonParseException("Expected a project with id, slug, and vcs_info")
                }
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}
