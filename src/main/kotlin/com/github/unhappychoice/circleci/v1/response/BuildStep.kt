package com.github.unhappychoice.circleci.v1.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString

data class BuildStep(
  @Redacted val name: String,
  val actions: List<BuildAction>
) {
  override fun toString() = redactedToString(this)
}
