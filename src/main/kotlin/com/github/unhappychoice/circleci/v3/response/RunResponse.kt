package com.github.unhappychoice.circleci.v3.response

import com.google.gson.annotations.SerializedName

data class RunResponse(val data: Data) {
    data class Data(val id: String, val attributes: Attributes)

    data class Attributes(
        val phase: String,
        @SerializedName("current_outcome") val currentOutcome: String?,
        val errors: List<RunError>? = null,
        @SerializedName("created_at") val createdAt: String = "",
        val number: Long = 0L
    ) {
        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        constructor(phase: String, currentOutcome: String?) : this(phase, currentOutcome, errors = null)

        @Deprecated("Retained for JVM binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(
            phase: String = this.phase,
            currentOutcome: String? = this.currentOutcome
        ): Attributes = copy(phase, currentOutcome, errors = errors, createdAt = createdAt, number = number)
    }
}
