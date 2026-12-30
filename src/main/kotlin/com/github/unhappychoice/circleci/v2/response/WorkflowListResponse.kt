package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(PageAdapterFactory::class, nullSafe = false)
data class WorkflowListResponse(
    val items: List<Workflow>,
    @SerializedName("next_page_token")
    @JsonAdapter(StrictStringAdapter::class)
    val nextPageToken: String?
)
