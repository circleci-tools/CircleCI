package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Project
import com.github.unhappychoice.circleci.v1.response.User
import io.reactivex.rxjava3.core.Observable
import retrofit2.http.GET

/** Request bindings shared by the V1 and V1.1 clients. */
interface LegacyRequests {
  /** Provides information about the signed-in user. */
  @GET("me")
  fun getMe(): Observable<User>

  /** Lists the projects you follow on CircleCI. See [Project.branches] for Cloud branch data availability. */
  @GET("projects")
  fun getProjects(): Observable<List<Project>>
}

// Keep getRecentBuilds declared on both public clients for Kotlin default-argument binary compatibility.
internal const val LEGACY_RECENT_BUILDS_ROUTE = "recent-builds"
internal const val LEGACY_RECENT_BUILDS_OFFSET_QUERY = "offset"
internal const val LEGACY_RECENT_BUILDS_LIMIT_QUERY = "limit"
internal const val LEGACY_RECENT_BUILDS_OFFSET = 0
internal const val LEGACY_RECENT_BUILDS_LIMIT = 20
