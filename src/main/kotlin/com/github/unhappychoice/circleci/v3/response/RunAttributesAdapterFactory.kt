package com.github.unhappychoice.circleci.v3.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class RunAttributesAdapterFactory : TypeAdapterFactory {
    @Suppress("UNCHECKED_CAST")
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val wireAdapter = gson.getAdapter(RunAttributes::class.java)
        val adapter = when (type.rawType) {
            RunResponse.Attributes::class.java -> wireAdapter.adapt(RunAttributes::toDetail) {
                RunAttributes(it.phase, it.currentOutcome, it.createdAt, it.number, it.errors, it.warnings)
            }
            RunListResponse.Attributes::class.java -> wireAdapter.adapt(RunAttributes::toSummary) {
                RunAttributes(it.phase, it.currentOutcome, it.createdAt, it.number, it.errors, it.warnings, it.workflows)
            }
            else -> return null
        }
        return adapter as TypeAdapter<T>
    }

    private fun <T> TypeAdapter<RunAttributes>.adapt(
        decode: (RunAttributes) -> T,
        encode: (T) -> RunAttributes
    ): TypeAdapter<T> = object : TypeAdapter<T>() {
        override fun read(reader: JsonReader): T = decode(this@adapt.read(reader))

        override fun write(writer: JsonWriter, value: T) = this@adapt.write(writer, encode(value))
    }
}

private data class RunAttributes(
    val phase: String? = null,
    @SerializedName("current_outcome") val currentOutcome: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    val number: Long = 0L,
    val errors: List<RunError>? = null,
    val warnings: List<RunWarning>? = null,
    val workflows: RunListResponse.WorkflowSummary? = null
) {
    fun toDetail() = RunResponse.Attributes(
        phase = phase.orEmpty(),
        currentOutcome = currentOutcome,
        errors = errors,
        warnings = warnings,
        createdAt = createdAt.orEmpty(),
        number = number
    )

    fun toSummary() = RunListResponse.Attributes(
        phase = phase ?: throw JsonSyntaxException("Expected a phase in run listing attributes"),
        currentOutcome = currentOutcome,
        createdAt = createdAt ?: throw JsonSyntaxException("Expected a creation timestamp in run listing attributes"),
        number = number,
        errors = errors,
        warnings = warnings,
        workflows = workflows
    )
}
