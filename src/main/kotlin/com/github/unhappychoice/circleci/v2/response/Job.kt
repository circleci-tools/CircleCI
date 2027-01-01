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

@JsonAdapter(JobAdapterFactory::class, nullSafe = false)
data class Job(
    val id: String,
    val name: String,
    val type: String,
    val status: String,
    @SerializedName("job_number") val jobNumber: Long?,
    @SerializedName("project_slug") val projectSlug: String?,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("stopped_at") val stoppedAt: String?,
    @SerializedName("approval_request_id") val approvalRequestId: String?,
    @SerializedName("dependencies") val dependencies: List<String>,
    @SerializedName("requires") val requires: Map<String, List<String>>? = null,
    @SerializedName("approved_by") val approvedBy: String? = null,
    @SerializedName("canceled_by") val canceledBy: String? = null
)

data class JobListResponse(
    val items: List<Job>,
    @SerializedName("next_page_token") val nextPageToken: String?
)

internal class JobAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val value = delegate.read(reader) ?: throw JsonParseException("Expected a non-null workflow job")
                validate(value as Job)
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(job: Job) {
        required("id", job.id)
        required("name", job.name)
        required("type", job.type)
        required("status", job.status)
        required("started_at", job.startedAt)
        validateList("dependencies", job.dependencies)
        job.requires?.forEach { (dependency, conditions) ->
            validateList("requires[$dependency]", conditions)
        }
    }

    private fun validateList(field: String, values: List<String?>?) {
        val index = required(field, values).indexOf(null)
        if (index >= 0) throw JsonParseException("Expected a non-null workflow job field: $field[$index]")
    }

    private fun <T : Any> required(field: String, value: T?): T =
        value ?: throw JsonParseException("Expected a non-null workflow job field: $field")
}
