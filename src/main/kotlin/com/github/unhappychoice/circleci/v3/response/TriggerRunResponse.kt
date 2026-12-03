package com.github.unhappychoice.circleci.v3.response

data class TriggerRunResponse(val data: Data) {
    data class Data @JvmOverloads constructor(val id: String, val references: References? = null)

    data class References(val project: Project)

    data class Project(val id: String)
}
