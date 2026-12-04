package com.github.unhappychoice.circleci.v3.response

data class TriggerRunResponse(val data: Data) {
    data class Data @JvmOverloads constructor(val id: String, val references: References? = null) {
        @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(id: String = this.id): Data = copy(id, references)
    }

    data class References(val project: Project)

    data class Project(val id: String)
}
