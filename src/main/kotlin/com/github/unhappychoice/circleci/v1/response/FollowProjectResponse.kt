package com.github.unhappychoice.circleci.v1.response

data class FollowProjectResponse(
  val followed: Boolean,
  val firstBuild: Build?
)
