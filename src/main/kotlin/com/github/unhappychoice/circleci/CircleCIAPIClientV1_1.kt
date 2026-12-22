package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.*
import com.github.unhappychoice.circleci.v1.response.*
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import retrofit2.http.*

interface CircleCIAPIClientV1_1 : LegacyRequests {
    /**
     * GET: /project/:vcs-type/:username/:project
     *
     * Returns summaries for up to 20 recent builds for the project by default (`offset=0&limit=20`).
     * Call `getProjectBuilds(vcsType, userName, project, limit = 30)` to request up to 30 builds.
     */
    @GET("project/{vcs-type}/{username}/{project}")
    fun getProjectBuilds(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20
    ): Observable<List<Build>>

    /**
     * GET: /project/:vcs-type/:username/:project/tree/:branch
     *
     * Returns summaries for up to 20 recent builds for the branch by default (`offset=0&limit=20`).
     * Call `getBranchBuilds(vcsType, userName, project, branch, limit = 30)` to request up to 30 builds.
     */
    @GET("project/{vcs-type}/{username}/{project}/tree/{branch}")
    fun getBranchBuilds(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("branch") branch: String,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20
    ): Observable<List<Build>>

    /**
     * Returns build summaries ordered by `build_num`. Calling `getRecentBuilds()` requests up to 20 builds.
     * Call `getRecentBuilds(limit = 30)` to request up to 30 builds.
     */
    @GET(LEGACY_RECENT_BUILDS_ROUTE)
    fun getRecentBuilds(
        @Query(LEGACY_RECENT_BUILDS_OFFSET_QUERY) offset: Int = LEGACY_RECENT_BUILDS_OFFSET,
        @Query(LEGACY_RECENT_BUILDS_LIMIT_QUERY) limit: Int = LEGACY_RECENT_BUILDS_LIMIT
    ): Observable<List<Build>>

    /**
     * GET: /project/:vcs-type/:username/:project/:build_num
     *
     * Full details for a single build. The response includes all of the fields from the build summary.
     * This is also the payload for the [notification webhooks](/docs/configuration/#notify), in which case
     * this object is the value to a key named 'payload'.
     */
    @GET("project/{vcs-type}/{username}/{project}/{build_num}")
    fun getBuild(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("build_num") buildNumber: Int
    ): Observable<Build>

    /**
     * GET: /project/:vcs-type/:username/:project/:build_num/artifacts
     *
     * List the artifacts produced by a given build.
     */
    @GET("project/{vcs-type}/{username}/{project}/{build_num}/artifacts")
    fun getArtifacts(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("build_num") buildNumber: Int
    ): Observable<List<Artifact>>

    /**
     * POST: /project/:vcs-type/:username/:project/follow
     *
     * Follow a new project on CircleCI and return the follow status and any first build.
     */
    @POST("project/{vcs-type}/{username}/{project}/follow")
    fun followProject(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String
    ): Observable<FollowProjectResponse>

    /**
     * POST: /project/:vcs-type/:username/:project/:build_num/retry
     *
     * Retries the build, returns a summary of the new build.
     */
    @Deprecated(
        "This endpoint returns HTTP 410 Gone starting February 1, 2027. " +
        "For CircleCI Cloud use POST /api/v3/workflows/{workflow-id}/rerun; " +
        "for CircleCI Server use the v2 rerunWorkflow endpoint."
    )
    @POST("project/{vcs-type}/{username}/{project}/{build_num}/retry")
    fun retryBuild(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("build_num") buildNumber: Int
    ): Observable<Build>

    /**
     * POST: /project/:vcs-type/:username/:project/:build_num/cancel
     *
     * Cancels the build, returns a summary of the build.
     */
    @POST("project/{vcs-type}/{username}/{project}/{build_num}/cancel")
    fun cancelBuild(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("build_num") buildNumber: Int
    ): Observable<Build>

    /**
     * POST: /project/:vcs-type/:username/:project/:build_num/ssh-users
     *
     * Adds a user to the build's SSH permissions.
     */
    @POST("project/{vcs-type}/{username}/{project}/{build_num}/ssh-users")
    fun addSSHUser(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("build_num") buildNumber: Int
    ): Observable<Build>

    /**
     * POST: /project/:vcs-type/:username/:project
     *
     * Triggers a new build, returns a summary of the build. Optional build parameters can be set using an experimental API.
     */
    @Deprecated(
        "This endpoint returns HTTP 410 Gone starting February 1, 2027. " +
        "For CircleCI Cloud use clientV3().triggerRun() with a pipeline definition ID. " +
        "For CircleCI Server use triggerNewPipeline(projectSlug, request) with " +
        "TriggerNewPipelineRequest and top-level branch or tag and parameters."
    )
    @POST("project/{vcs-type}/{username}/{project}")
    fun triggerNewBuild(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Body request: TriggerNewBuildRequest
    ): Observable<Build>

    /**
     * POST: /project/:vcs-type/:username/:project/tree/:branch
     *
     * Triggers a new build, returns a summary of the build. Optional build parameters can be set using an experimental API.
     */
    @Deprecated(
        "This endpoint returns HTTP 410 Gone starting February 1, 2027. " +
        "For CircleCI Cloud use clientV3().triggerRun() with a pipeline definition ID. " +
        "For CircleCI Server use triggerNewPipeline(projectSlug, request) with " +
        "TriggerNewPipelineRequest and top-level branch or tag and parameters."
    )
    @POST("project/{vcs-type}/{username}/{project}/tree/{branch}")
    fun triggerNewBuildWithBranch(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("branch") branch: String,
        @Body request: TriggerNewBuildWithBranchRequest
    ): Observable<Build>

    /**
     * DELETE: /project/:vcs-type/:username/:project/build-cache
     *
     * Clears the cache for a project.
     */
    @DELETE("project/{vcs-type}/{username}/{project}/build-cache")
    fun deleteCache(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String
    ): Completable

    /**
     * POST: /project/:vcs-type/:username/:project/ssh-key
     *
     * Create an ssh key used to access external systems that require SSH key-based authentication
     */
    @POST("project/{vcs-type}/{username}/{project}/ssh-key")
    fun addSshKey(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Body request: AddSshKeyRequest
    ): Completable

    /**
     * GET: /project/:vcs-type/:username/:project/checkout-key
     *
     * Lists checkout keys.
     */
    @GET("project/{vcs-type}/{username}/{project}/checkout-key")
    fun getCheckoutKeys(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String
    ): Observable<List<CheckoutKey>>

    /** Lists checkout keys. Pass `sha256` to request SHA-256 fingerprints. */
    @GET("project/{vcs-type}/{username}/{project}/checkout-key")
    fun getCheckoutKeys(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Query("digest") digest: String?
    ): Observable<List<CheckoutKey>>

    /**
     * POST: /project/:vcs-type/:username/:project/checkout-key
     *
     * Create a new checkout key.
     */
    @POST("project/{vcs-type}/{username}/{project}/checkout-key")
    fun createCheckoutKey(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Body request: CreateCheckoutKeyRequest
    ): Observable<CheckoutKey>

    /**
     * GET: /project/:vcs-type/:username/:project/checkout-key/:fingerprint
     *
     * Get a checkout key.
     */
    @GET("project/{vcs-type}/{username}/{project}/checkout-key/{fingerprint}")
    fun getCheckoutKey(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("fingerprint") fingerprint: String
    ): Observable<CheckoutKey>

    /**
     * DELETE: /project/:vcs-type/:username/:project/checkout-key/:fingerprint
     *
     * Delete a checkout key.
     */
    @DELETE("project/{vcs-type}/{username}/{project}/checkout-key/{fingerprint}")
    fun deleteCheckoutKey(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("fingerprint") fingerprint: String
    ): Completable

    /**
     * POST: /user/ssh-key
     *
     * Adds a CircleCI key to your GitHub User account.
     */
    @POST("user/ssh-key")
    fun addUserSshKey(@Body request: AddSshKeyRequest): Observable<Unit>

    /**
     * POST: /user/heroku-key
     *
     * Adds your Heroku API key to CircleCI, takes apikey as form param name.
     */
    @FormUrlEncoded
    @OmitInvocation
    @POST("/user/heroku-key")
    fun addHerokuKey(@Field("apikey") apikey: String): Completable

    /**
     * GET: /project/:vcs-type/:username/:project/:build_num/tests
     *
     * Provides test metadata for a job.
     */
    @GET("project/{vcs-type}/{username}/{project}/{build_num}/tests")
    fun getTestMetadata(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("build_num") buildNumber: Int
    ): Observable<TestMetadataResponse>

    /**
     * GET: /project/:vcs-type/:username/:project/envvar
     *
     * Lists the environment variables for a project.
     */
    @GET("project/{vcs-type}/{username}/{project}/envvar")
    fun getEnvironmentVariables(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String
    ): Observable<List<EnvironmentVariable>>

    /**
     * GET: /project/:vcs-type/:username/:project/envvar/:name
     *
     * Gets the hidden value of an environment variable.
     */
    @GET("project/{vcs-type}/{username}/{project}/envvar/{name}")
    fun getEnvironmentVariable(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("name") name: String
    ): Observable<EnvironmentVariable>

    /**
     * GET: /project/:vcs-type/:username/:project/latest/artifacts
     *
     * Returns an array of artifacts produced by the latest job run on a given branch.
     */
    @GET("project/{vcs-type}/{username}/{project}/latest/artifacts")
    fun getLatestArtifacts(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Query("branch") branch: String? = null,
        @Query("filter") filter: String? = null
    ): Observable<List<Artifact>>

    /**
     * POST: /project/:vcs-type/:username/:project/build
     *
     * Triggers a pipeline of the specified project, by branch, revision, or tag.
     */
    @Deprecated(
        "This endpoint returns HTTP 410 Gone starting February 1, 2027. " +
        "For CircleCI Cloud use clientV3().triggerRun() with a pipeline definition ID. " +
        "For CircleCI Server use triggerNewPipeline(projectSlug, request) with " +
        "TriggerNewPipelineRequest and top-level branch or tag and parameters."
    )
    @POST("project/{vcs-type}/{username}/{project}/build")
    fun triggerPipeline(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Body request: TriggerPipelineRequest
    ): Observable<TriggerPipelineResponse>

    /**
     * POST: /project/:vcs-type/:username/:project/envvar
     *
     * Creates a new environment variable.
     */
    @POST("project/{vcs-type}/{username}/{project}/envvar")
    fun addEnvironmentVariable(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Body request: AddEnvironmentVariableRequest
    ): Observable<EnvironmentVariable>

    /**
     * DELETE: /project/:vcs-type/:username/:project/ssh-key
     *
     * Deletes an SSH key from the system by fingerprint.
     */
    @HTTP(method = "DELETE", path = "project/{vcs-type}/{username}/{project}/ssh-key", hasBody = true)
    fun deleteSshKey(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Body request: DeleteSshKeyRequest
    ): Completable

    /**
     * DELETE: /project/:vcs-type/:username/:project/envvar/:name
     *
     * Deletes an environment variable.
     */
    @DELETE("project/{vcs-type}/{username}/{project}/envvar/{name}")
    fun deleteEnvironmentVariable(
        @Path("vcs-type") vcsType: String,
        @Path("username") userName: String,
        @Path("project") project: String,
        @Path("name") name: String
    ): Completable
}
