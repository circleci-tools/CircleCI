package com.github.unhappychoice.circleci.v3.response

import com.google.gson.annotations.SerializedName

data class RunResponse(val data: Data) {
    data class Data(val id: String, val attributes: Attributes, val references: References? = null) {
        val branch: String? get() = references?.event?.attributes?.vcs?.branch
        val tag: String? get() = references?.event?.attributes?.vcs?.tag
        val revision: String? get() = references?.event?.attributes?.vcs?.revision

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(id: String, attributes: Attributes) : this(id, attributes, references = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(id: String = this.id, attributes: Attributes = this.attributes): Data =
            copy(id, attributes, references = this.references)
    }

    data class References(val event: Event?)

    data class Event(val attributes: EventAttributes?)

    data class EventAttributes(val vcs: RunListResponse.Vcs?)

    data class Attributes(
        val phase: String,
        @SerializedName("current_outcome") val currentOutcome: String?,
        val errors: List<RunError>? = null,
        val warnings: List<RunWarning>? = null
    ) {
        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(phase: String, currentOutcome: String?) : this(phase, currentOutcome, errors = null, warnings = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome
        ): Attributes = copy(phase, currentOutcome, errors = this.errors, warnings = this.warnings)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(
            phase: String,
            currentOutcome: String?,
            errors: List<RunError>? = null
        ) : this(phase, currentOutcome, errors, warnings = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome,
            errors: List<RunError>? = this.errors
        ): Attributes = copy(phase, currentOutcome, errors, warnings = this.warnings)
    }
}
