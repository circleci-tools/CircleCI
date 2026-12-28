package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class RunAttributesAdapterFactory : TypeAdapterFactory {
    @Suppress("UNCHECKED_CAST")
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val adapter = when (type.rawType) {
            RunResponse.Attributes::class.java -> gson.getAdapter(RunAttributes::class.java).adapt(RunAttributes::toDetail) {
                RunAttributes(it.phase, it.currentOutcome, it.createdAt, it.number, it.errors, it.warnings)
            }
            RunListResponse.Attributes::class.java ->
                gson.getAdapter(RunListingAttributes::class.java).adapt(RunListingAttributes::toSummary) {
                    RunListingAttributes(
                        it.phase, it.currentOutcome, it.createdAt, it.number, it.errors, it.warnings,
                        it.workflows?.let(::ListingWorkflows)
                    )
                }
            else -> return null
        }
        return adapter as TypeAdapter<T>
    }

    private fun <W, T> TypeAdapter<W>.adapt(
        decode: (W) -> T,
        encode: (T) -> W
    ): TypeAdapter<T> = object : TypeAdapter<T>() {
        override fun read(reader: JsonReader): T {
            val value = this@adapt.read(reader)
            if (value is RunAttributes) value.validateDiagnostics()
            return decode(value)
        }

        override fun write(writer: JsonWriter, value: T) = this@adapt.write(writer, encode(value))
    }
}

private open class RunAttributes(
    @JsonAdapter(StrictStringAdapter::class) val phase: String? = null,
    @SerializedName("current_outcome") val currentOutcome: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @JsonAdapter(PipelineNumberAdapter::class) val number: Long? = null,
    val errors: List<RunError>? = null,
    val warnings: List<RunWarning>? = null
) {
    fun validateDiagnostics() {
        errors?.validateEntries("errors", RunError::type, RunError::message)
        warnings?.validateEntries("warnings", RunWarning::type, RunWarning::message)
    }

    fun toDetail() = RunResponse.Attributes(
        phase = phase.orEmpty(),
        currentOutcome = currentOutcome,
        errors = errors,
        warnings = warnings,
        createdAt = createdAt.orEmpty(),
        number = number ?: 0L
    )

    private fun <T : Any> List<T?>.validateEntries(
        field: String,
        type: (T) -> String?,
        message: (T) -> String?
    ) {
        forEachIndexed { index, entry ->
            if (entry == null) throw JsonSyntaxException("Expected a diagnostic at $field[$index]")
            if (type(entry) == null) throw JsonSyntaxException("Expected a string at $field[$index].type")
            if (message(entry) == null) throw JsonSyntaxException("Expected a string at $field[$index].message")
        }
    }
}

private class PipelineNumberAdapter : TypeAdapter<Long>() {
    override fun read(reader: JsonReader): Long {
        val path = reader.path
        val number = reader.nextString().toBigDecimalOrNull()
            ?: throw JsonSyntaxException("Expected a pipeline number at $path")
        return try {
            number.longValueExact()
        } catch (error: ArithmeticException) {
            throw JsonSyntaxException("Expected a signed 64-bit pipeline number at $path", error)
        }
    }

    override fun write(writer: JsonWriter, value: Long) {
        writer.value(value)
    }
}

private class RunListingAttributes(
    phase: String? = null,
    currentOutcome: String? = null,
    createdAt: String? = null,
    number: Long? = null,
    errors: List<RunError>? = null,
    warnings: List<RunWarning>? = null,
    private val workflows: ListingWorkflows? = null
) : RunAttributes(phase, currentOutcome, createdAt, number, errors, warnings) {
    fun toSummary() = RunListResponse.Attributes(
        phase = phase ?: throw JsonSyntaxException("Expected a phase in run listing attributes"),
        currentOutcome = currentOutcome,
        createdAt = createdAt ?: throw JsonSyntaxException("Expected a creation timestamp in run listing attributes"),
        number = number ?: throw JsonSyntaxException("Expected a pipeline number in run listing attributes"),
        errors = errors,
        warnings = warnings,
        workflows = workflows?.toSummary()
    )
}

private class ListingWorkflows(
    private val items: List<RunListResponse.Workflow>? = null,
    @SerializedName("count_by_phase") private val countByPhase: Map<String, Int?>? = null,
    @SerializedName("count_by_outcome") private val countByOutcome: Map<String, Int?>? = null,
    @SerializedName("total_count") private val totalCount: Int? = null,
    @SerializedName("is_truncated") private val isTruncated: JsonElement? = null
) {
    constructor(summary: RunListResponse.WorkflowSummary) : this(
        summary.items, summary.countByPhase, summary.countByOutcome, summary.totalCount, JsonPrimitive(summary.isTruncated)
    )

    fun toSummary() = RunListResponse.WorkflowSummary(
        items = items ?: throw missingField("items"),
        countByPhase = counts(countByPhase, "count_by_phase"),
        countByOutcome = counts(countByOutcome, "count_by_outcome"),
        totalCount = totalCount ?: throw missingField("total_count"),
        isTruncated = (isTruncated as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean
            ?: throw missingField("is_truncated")
    )

    private fun counts(values: Map<String, Int?>?, field: String): Map<String, Int> =
        values?.mapValues { (key, count) ->
            count ?: throw JsonSyntaxException("Expected a count for $field.$key in workflow summary")
        } ?: throw missingField(field)

    private fun missingField(field: String) = JsonSyntaxException("Expected $field in workflow summary")
}
