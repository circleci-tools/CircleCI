package com.github.unhappychoice.circleci.v3.response

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(ListResponseAdapterFactory::class)
data class ProjectListResponse(val data: List<ProjectSummary>, val page: Page) {
    data class ProjectSummary(val id: String, val attributes: Attributes, val references: References)

    data class Attributes(val name: String, @SerializedName("is_followed") val isFollowed: Boolean)

    data class References(val org: Organization)

    data class Organization(val id: String, val attributes: OrganizationAttributes)

    data class OrganizationAttributes(val name: String)

    data class Page(val next: String?, val prev: String?)
}
