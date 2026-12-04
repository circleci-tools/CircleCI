package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.request.TriggerRunRequest
import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import io.reactivex.rxjava3.core.Observable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface CircleCIAPIClientV3 {
    @GET("projects")
    fun listOrganizationProjects(
        @Query("filter[org_id]") organizationId: String,
        @Query("page[limit]") pageSize: Int? = null,
        @Query("page[cursor]") cursor: String? = null
    ): Observable<ProjectListResponse>

    @GET("projects?filter%5Bfollowing%5D=true")
    fun listFollowedProjects(
        @Query("page[limit]") pageSize: Int? = null,
        @Query("page[cursor]") cursor: String? = null
    ): Observable<ProjectListResponse>

    @POST("runs")
    fun triggerRun(
        @Body request: TriggerRunRequest,
        @Query("filter[project_id]") projectId: String? = null
    ): Observable<TriggerRunResponse>

    @GET("runs/{id}")
    fun getRun(@Path("id") id: String): Observable<RunResponse>

    @GET("runs")
    fun listProjectRuns(
        @Query("filter[project_id]") projectId: String,
        @Query("page[limit]") pageSize: Int? = null,
        @Query("page[cursor]") cursor: String? = null
    ): Observable<RunListResponse>

    @GET("runs?filter%5Buser_id%5D=me")
    fun listMyRuns(
        @Query("page[limit]") pageSize: Int? = null,
        @Query("page[cursor]") cursor: String? = null
    ): Observable<RunListResponse>
}
