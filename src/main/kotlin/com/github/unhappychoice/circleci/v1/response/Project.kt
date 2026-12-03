package com.github.unhappychoice.circleci.v1.response

/**
 * A project returned by API v1 and v1.1 project listings.
 *
 * @property branches Build information by branch. CircleCI Cloud can omit this field during
 * the November 17 and December 1, 2026 UTC brownouts and removes it on December 7, 2026.
 * Gson decodes an omitted field as `null`, indicating unavailable branch data.
 * See [CircleCI's migration guidance](https://circleci.com/changelog/deprecation-of-branches-data-in-the-v1-and-v1-1-project-and-settings-apis/) for API v3 project listings.
 */
data class Project(
  val branches: Map<String, Any>?,
  val parallel: Int?,
  val reponame: String?,
  val username: String?,
  val vcsUrl: String?
)
