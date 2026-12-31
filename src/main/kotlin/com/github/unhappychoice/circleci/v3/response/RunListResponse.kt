package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(ListResponseAdapterFactory::class)
data class RunListResponse(val data: List<RunSummary>, val page: Page) {
    @JsonAdapter(RunSummaryDeserializer::class, nullSafe = false)
    data class RunSummary(val id: String, val attributes: Attributes, val references: References?) {
        val branch: String? get() = vcs?.branch
        val tag: String? get() = vcs?.tag
        val revision: String? get() = vcs?.revision

        private val vcs: RunListResponse.Vcs?
            get() = runVcs(references, References::event, Event::attributes, EventAttributes::vcs)
    }

    @JsonAdapter(RunAttributesAdapterFactory::class)
    data class Attributes(
        val phase: String,
        val currentOutcome: String?,
        val createdAt: String,
        val number: Long,
        val errors: List<RunError>? = null,
        val warnings: List<RunWarning>? = null,
        val workflows: WorkflowSummary? = null
    ) {
        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(phase: String, currentOutcome: String?, createdAt: String, number: Long) :
            this(phase, currentOutcome, createdAt, number, errors = null, warnings = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome,
            createdAt: String = this.createdAt,
            number: Long = this.number
        ): Attributes = copy(phase, currentOutcome, createdAt, number, errors, warnings, workflows)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(
            phase: String,
            currentOutcome: String?,
            createdAt: String,
            number: Long,
            errors: List<RunError>? = null
        ) : this(phase, currentOutcome, createdAt, number, errors, warnings = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome,
            createdAt: String = this.createdAt,
            number: Long = this.number,
            errors: List<RunError>? = this.errors
        ): Attributes = copy(phase, currentOutcome, createdAt, number, errors, warnings, workflows)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(
            phase: String,
            currentOutcome: String?,
            createdAt: String,
            number: Long,
            errors: List<RunError>? = null,
            warnings: List<RunWarning>? = null
        ) : this(phase, currentOutcome, createdAt, number, errors, warnings, workflows = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome,
            createdAt: String = this.createdAt,
            number: Long = this.number,
            errors: List<RunError>? = this.errors,
            warnings: List<RunWarning>? = this.warnings
        ): Attributes = copy(phase, currentOutcome, createdAt, number, errors, warnings, workflows)
    }

    data class WorkflowSummary(
        val items: List<Workflow>,
        @SerializedName("count_by_phase") val countByPhase: Map<String, Int>,
        @SerializedName("count_by_outcome") val countByOutcome: Map<String, Int>,
        @SerializedName("total_count") val totalCount: Int,
        @SerializedName("is_truncated") val isTruncated: Boolean
    )

    @JsonAdapter(RunListingWorkflowDeserializer::class, nullSafe = false)
    data class Workflow(val id: String)

    @JsonAdapter(RunReferencesDeserializer::class)
    data class References(val event: Event?, val project: Project)

    data class Event(val attributes: EventAttributes?)

    data class EventAttributes(val vcs: Vcs?)

    data class Vcs(val branch: String?, val revision: String?, val tag: String? = null) {
        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(branch: String?, revision: String?) : this(branch, revision, tag = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(branch: String? = this.branch, revision: String? = this.revision): Vcs =
            copy(branch, revision, tag = this.tag)
    }

    data class Project(val id: String)

    data class Page(
        @JsonAdapter(StrictStringAdapter::class) val next: String?,
        @JsonAdapter(StrictStringAdapter::class) val prev: String?
    )
}

internal class RunListingWorkflowDeserializer : JsonDeserializer<RunListResponse.Workflow> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): RunListResponse.Workflow {
        val id = (json as? JsonObject)?.get("id")
        if (id !is JsonPrimitive || !id.isString || id.asString.isBlank()) {
            throw JsonSyntaxException("Expected a nonblank string workflow ID")
        }
        return RunListResponse.Workflow(id.asString)
    }
}
