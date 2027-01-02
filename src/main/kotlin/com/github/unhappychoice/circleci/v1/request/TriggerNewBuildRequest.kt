package com.github.unhappychoice.circleci.v1.request

import com.github.unhappychoice.circleci.LosslessParametersAdapterFactory
import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter

data class TriggerNewBuildRequest(
  val tag: String? = null,
  val revision: String? = null,
  val parallel: Int? = null,
  @JsonAdapter(LosslessParametersAdapterFactory::class)
  @Redacted val buildParameters: Map<String, Any?>? = null
) {
  override fun toString() = redactedToString(this)
}
