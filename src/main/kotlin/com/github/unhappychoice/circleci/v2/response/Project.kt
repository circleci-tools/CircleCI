package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.StrictStringAdapter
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

@JsonAdapter(ProjectAdapterFactory::class, nullSafe = false)
data class ProjectEnvironmentVariable @JvmOverloads constructor(
    @JsonAdapter(StrictStringAdapter::class) val name: String,
    @Redacted @JsonAdapter(StrictStringAdapter::class) val value: String,
    @SerializedName("created-at") val createdAt: String? = null
) {
    @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(name: String = this.name, value: String = this.value): ProjectEnvironmentVariable =
        copy(name, value, createdAt)

    override fun toString() = redactedToString(this)
}

@JsonAdapter(ProjectAdapterFactory::class, nullSafe = false)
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
                when (value) {
                    is Project -> validate(value)
                    is ProjectEnvironmentVariable -> {
                        required("name", value.name)
                        required("value", value.value)
                    }
                    is ProjectEnvironmentVariableListResponse -> required("items", value.items)
                    else -> throw JsonParseException("Expected a non-null project response")
                }
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(project: Project) {
        required("id", project.id)
        required("slug", project.slug)
        required("name", project.name)
        required("organization_name", project.organizationName)
        required("organization_slug", project.organizationSlug)
        required("organization_id", project.organizationId)
        val vcsInfo = required("vcs_info", project.vcsInfo)
        required("vcs_info.vcs_url", vcsInfo.vcsUrl)
        required("vcs_info.provider", vcsInfo.provider)
        required("vcs_info.default_branch", vcsInfo.defaultBranch)
    }

    private fun <T : Any> required(field: String, value: T?): T =
        value ?: throw JsonParseException("Expected a non-null project field: $field")
}
