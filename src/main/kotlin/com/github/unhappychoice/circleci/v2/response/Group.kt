package com.github.unhappychoice.circleci.v2.response

import com.google.gson.annotations.SerializedName

data class Group(
    val id: String? = null,
    val name: String? = null,
    @SerializedName("organization_id") val organizationId: String? = null,
    val description: String? = null
)

data class GroupListResponse @JvmOverloads constructor(
    val items: List<Group> = emptyList(),
    @SerializedName("next_page_token") val nextPageToken: String? = null,
    @SerializedName("total_count") val totalCount: Int? = null
) {
    @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(items: List<Group> = this.items, nextPageToken: String? = this.nextPageToken): GroupListResponse =
        copy(items, nextPageToken, totalCount)
}
