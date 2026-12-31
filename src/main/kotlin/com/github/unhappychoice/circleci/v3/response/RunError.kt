package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.annotations.JsonAdapter

data class RunError(
    @JsonAdapter(StrictStringAdapter::class) val type: String,
    @JsonAdapter(StrictStringAdapter::class) val message: String
)
