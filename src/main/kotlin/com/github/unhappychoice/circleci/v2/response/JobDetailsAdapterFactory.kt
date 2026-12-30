package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class JobDetailsAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        val body = gson.getAdapter(JobDetailsBody::class.java)
        return object : TypeAdapter<T>() {
            @Suppress("UNCHECKED_CAST")
            override fun read(reader: JsonReader): T =
                required("job", body.read(reader)).toJobDetails() as T

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}

private class JobDetailsBody(
    val name: String?,
    val number: Long?,
    val status: String?,
    val duration: Long?,
    @SerializedName("web_url") val webUrl: String?,
    val project: JobDetails.Project?,
    val executor: JobDetails.Executor?,
    val parallelism: Long?,
    @SerializedName("parallel_runs") val parallelRuns: List<ParallelRunBody?>?,
    @SerializedName("latest_workflow") val latestWorkflow: JobDetails.LatestWorkflow?,
    val pipeline: JobDetails.Pipeline?,
    val organization: JobDetails.Organization?,
    val contexts: List<JobDetails.Context?>?,
    val messages: List<JobDetails.Message?>?,
    @SerializedName("created_at") val createdAt: String?,
    @SerializedName("queued_at") val queuedAt: String?,
    @SerializedName("started_at") val startedAt: String?,
    @SerializedName("stopped_at") val stoppedAt: String?
) {
    fun toJobDetails() = JobDetails(
        name = required("name", name),
        number = required("number", number),
        status = status,
        duration = duration,
        webUrl = required("web_url", webUrl),
        project = required("project", project).also {
            required("project.slug", it.slug)
            required("project.name", it.name)
            required("project.external_url", it.externalUrl)
        },
        executor = required("executor", executor).also {
            required("executor.type", it.type)
            required("executor.resource_class", it.resourceClass)
        },
        parallelism = required("parallelism", parallelism),
        parallelRuns = requiredItems("parallel_runs", parallelRuns) { path, run ->
            JobDetails.ParallelRun(required("$path.index", run.index), required("$path.status", run.status))
        },
        latestWorkflow = required("latest_workflow", latestWorkflow).also {
            required("latest_workflow.id", it.id)
            required("latest_workflow.name", it.name)
        },
        pipeline = required("pipeline", pipeline).also { required("pipeline.id", it.id) },
        organization = required("organization", organization).also { required("organization.name", it.name) },
        contexts = requiredItems("contexts", contexts) { path, context ->
            context.also { required("$path.name", it.name) }
        },
        messages = requiredItems("messages", messages) { path, message ->
            required("$path.type", message.type)
            required("$path.message", message.message)
            message
        },
        createdAt = required("created_at", createdAt),
        queuedAt = queuedAt,
        startedAt = startedAt,
        stoppedAt = stoppedAt
    )
}

private class ParallelRunBody(val index: Long?, val status: String?)

private fun <T : Any, R> requiredItems(field: String, items: List<T?>?, decode: (String, T) -> R): List<R> =
    required(field, items).mapIndexed { index, item ->
        val path = "$field[$index]"
        decode(path, required(path, item))
    }

private fun <T : Any> required(field: String, value: T?): T =
    value ?: throw JsonSyntaxException("Expected a non-null job details field: $field")
