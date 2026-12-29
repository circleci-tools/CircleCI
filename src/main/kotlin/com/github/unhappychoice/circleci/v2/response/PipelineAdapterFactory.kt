package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class PipelineAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val fields = gson.getAdapter(PipelineFields::class.java)
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            @Suppress("UNCHECKED_CAST")
            override fun read(reader: JsonReader): T {
                val record = fields.read(reader) ?: throw JsonSyntaxException("Expected a pipeline object")
                return record.toPipeline() as T
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}

private class PipelineFields(
    @JsonAdapter(StrictStringAdapter::class) val id: String? = null,
    val errors: List<Pipeline.PipelineError>? = null,
    @SerializedName("project_slug") val projectSlug: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null,
    val number: Long? = null,
    @JsonAdapter(NullablePipelineParametersAdapter::class)
    @SerializedName("trigger_parameters") val triggerParameters: Map<String, Any?>? = null,
    val state: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    val trigger: Pipeline.Trigger? = null,
    val vcs: Pipeline.Vcs? = null,
    val warnings: List<Pipeline.PipelineWarning>? = null
) {
    fun toPipeline() = Pipeline(
        id = id?.takeIf(String::isNotBlank) ?: throw JsonSyntaxException("Expected a non-blank pipeline id"),
        errors = errors ?: throw missingField("errors"),
        projectSlug = projectSlug ?: throw missingField("project_slug"),
        updatedAt = updatedAt,
        number = number ?: throw missingField("number"),
        triggerParameters = triggerParameters,
        state = state ?: throw missingField("state"),
        createdAt = createdAt ?: throw missingField("created_at"),
        trigger = trigger ?: throw missingField("trigger"),
        vcs = vcs,
        warnings = warnings
    )

    private fun missingField(field: String) = JsonSyntaxException("Expected $field in pipeline")
}
