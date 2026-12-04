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
        val warnings: List<RunWarning>? = null,
        @SerializedName("created_at") val createdAt: String = "",
        val number: Long = 0L
    ) {
        private constructor() : this("", null)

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
