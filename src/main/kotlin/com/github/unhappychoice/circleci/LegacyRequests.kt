package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import com.github.unhappychoice.circleci.v1.response.Project
import com.github.unhappychoice.circleci.v1.response.User
import io.reactivex.rxjava3.core.Observable
import retrofit2.http.GET
import retrofit2.http.Query

internal const val LEGACY_RECENT_BUILDS_OFFSET = 0
internal const val LEGACY_RECENT_BUILDS_LIMIT = 20

internal interface LegacyRequests {
  @GET("me")
  fun getMe(): Observable<User>

  @GET("projects")
  fun getProjects(): Observable<List<Project>>

  @GET("recent-builds")
  fun getRecentBuilds(@Query("offset") offset: Int, @Query("limit") limit: Int): Observable<List<Build>>
}

internal class LegacyV1Client(
  versioned: CircleCIAPIClientV1,
  private val shared: LegacyRequests
) : CircleCIAPIClientV1 by versioned {
  override fun getMe() = shared.getMe()
  override fun getProjects() = shared.getProjects()
  override fun getRecentBuilds(offset: Int, limit: Int) = shared.getRecentBuilds(offset, limit)
}

internal class LegacyV1_1Client(
  versioned: CircleCIAPIClientV1_1,
  private val shared: LegacyRequests
) : CircleCIAPIClientV1_1 by versioned {
  override fun getMe() = shared.getMe()
  override fun getProjects() = shared.getProjects()
  override fun getRecentBuilds(offset: Int, limit: Int) = shared.getRecentBuilds(offset, limit)
}
