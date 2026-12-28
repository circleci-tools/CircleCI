package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.annotations.JsonAdapter

data class RunResponse(val data: Data) {
    data class Data(
        @JsonAdapter(StrictStringAdapter::class) val id: String,
        val attributes: Attributes,
        val references: References? = null
    ) {
        val branch: String? get() = vcs?.branch
        val tag: String? get() = vcs?.tag
        val revision: String? get() = vcs?.revision

        private val vcs: RunListResponse.Vcs?
            get() = runVcs(references, References::event, Event::attributes, EventAttributes::vcs)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(id: String, attributes: Attributes) : this(id, attributes, references = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(id: String = this.id, attributes: Attributes = this.attributes): Data =
            copy(id, attributes, references = this.references)
    }

    data class References(val event: Event?)

    data class Event(val attributes: EventAttributes?)

    data class EventAttributes(val vcs: RunListResponse.Vcs?)

    @JsonAdapter(RunAttributesAdapterFactory::class)
    data class Attributes(
        val phase: String,
        val currentOutcome: String?,
        val errors: List<RunError>? = null,
        val warnings: List<RunWarning>? = null,
        val createdAt: String = "",
        val number: Long = 0L
    ) {
        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(phase: String, currentOutcome: String?) :
            this(phase, currentOutcome, createdAt = "")

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome
        ): Attributes = copy(phase, currentOutcome, this.errors, warnings, createdAt, number)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(
            phase: String,
            currentOutcome: String?,
            errors: List<RunError>? = null
        ) : this(phase, currentOutcome, errors, createdAt = "")

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome,
            errors: List<RunError>? = this.errors
        ): Attributes = copy(phase, currentOutcome, errors, warnings, createdAt, number)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(
            phase: String,
            currentOutcome: String?,
            errors: List<RunError>? = null,
            warnings: List<RunWarning>? = null
        ) : this(phase, currentOutcome, errors, warnings, createdAt = "")

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome,
            errors: List<RunError>? = this.errors,
            warnings: List<RunWarning>? = this.warnings
        ): Attributes = copy(phase, currentOutcome, errors, warnings, createdAt, number)
    }
}
