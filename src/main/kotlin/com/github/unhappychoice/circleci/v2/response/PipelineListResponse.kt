package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(PageAdapterFactory::class, nullSafe = false)
data class PipelineListResponse(
    val items: List<Pipeline>,
    @JsonAdapter(StrictStringAdapter::class)
    @SerializedName("next_page_token")
    val nextPageToken: String?
)
