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

private class JobDetailsBody {
    private var name: String? = null
    private var number: Long? = null
    private var status: String? = null
    private var duration: Long? = null
    @SerializedName("web_url") private var webUrl: String? = null
    private var project: JobDetails.Project? = null
    private var executor: JobDetails.Executor? = null
    private var parallelism: Long? = null
    @SerializedName("parallel_runs") private var parallelRuns: List<ParallelRunBody?>? = null
    @SerializedName("latest_workflow") private var latestWorkflow: JobDetails.LatestWorkflow? = null
    private var pipeline: JobDetails.Pipeline? = null
    private var organization: JobDetails.Organization? = null
    private var contexts: List<JobDetails.Context?>? = null
    private var messages: List<JobDetails.Message?>? = null
    @SerializedName("created_at") private var createdAt: String? = null
    @SerializedName("queued_at") private var queuedAt: String? = null
    @SerializedName("started_at") private var startedAt: String? = null
    @SerializedName("stopped_at") private var stoppedAt: String? = null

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

private class ParallelRunBody {
    var index: Long? = null
    var status: String? = null
}

private fun <T : Any, R> requiredItems(field: String, items: List<T?>?, decode: (String, T) -> R): List<R> =
    required(field, items).mapIndexed { index, item ->
        val path = "$field[$index]"
        decode(path, required(path, item))
    }

private fun <T : Any> required(field: String, value: T?): T =
    value ?: throw JsonSyntaxException("Expected a non-null job details field: $field")
