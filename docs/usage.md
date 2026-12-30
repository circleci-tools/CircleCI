# Usage and API Reference

See the [README](https://github.com/circleci-tools/CircleCI/blob/master/README.md) for runnable examples (quick start, asynchronous calls,
API v3 runs, artifact downloads, CircleCI Server) and [Getting Started](getting-started.md)
for a longer walkthrough that looks up a project, triggers a pipeline, and reads back its
workflows. This page indexes what each client exposes so you can find the right method
before reading its Retrofit declaration.

## Entry points

[`CircleCIAPIClient(token)`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClient.kt)
and `CircleCIAPIClient.async(token)` construct every client below for CircleCI Cloud.
`CircleCIAPIClient.server(token, instanceUrl)` and `.serverAsync(token, instanceUrl)`
return a [`CircleCIServerClient`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIServerClient.kt)
for the specified instance.

- `clientV2()` — [`CircleCIAPIClientV2`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV2.kt), the current API.
- `clientV3()` — [`CircleCIAPIClientV3`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV3.kt), triggering and polling pipeline runs.
- `client()` and `client1_1()` / `clinet1_1()` — deprecated V1 and V1.1 clients, kept for existing callers.

Request bodies live under `v1/request`, `v2/request`, and `v3/request`; responses live
under the matching `v1/response`, `v2/response`, and `v3/response` packages.

### Client configuration on master

Pass configuration directly to the constructor or factory. The application
reads `CIRCLECI_TOKEN` and `CIRCLECI_SERVER_URL` in the README examples.
The library does not read them automatically.

- `token` (`String`, required) — use a personal API token for the target Cloud
  or Server instance.
- `instanceUrl` (`String`, required for Server) — pass an HTTPS origin such as
  `https://ci.example.com:8443`. The Server factories append the API path
  and return a V2 client directly. On Cloud, call `clientV2()` to get that client.
- `maxPendingCalls` (`Int`, default `256`) — available on `async` and
  `serverAsync` only. The limit applies separately to subscriptions waiting
  for request preparation and prepared calls waiting to start HTTP requests.
  Set it to zero to disable waiting at both stages. Negative values are invalid.
  See [AsyncCallOverloadException](troubleshooting.md#why-do-i-get-asynccalloverloadexception).
- `artifactDownloadTimeout` (`java.time.Duration`, default five minutes) —
  applies to [artifact downloads](#downloading-artifacts), including redirects
  and body reads. Each API request keeps its own 30-second timeout.
  See [valid timeout values](troubleshooting.md#why-does-the-client-reject-my-artifact-download-timeout).
- `privateArtifactOrigins` (`Set<String>`, default empty) — HTTPS origins
  allowed to resolve to private addresses during artifact downloads. Each
  destination must match by scheme, host, and port. The Server instance
  itself is already allowed. Adding an origin does not grant it the API token.

## V2 (`clientV2()`)

On master, the V2 client exposes the following methods by resource. Each name
appears once, even when the client provides several overloads.

- **User** — `getMe`, `getUser`, `getCollaborations`.
- **Context** — `getContext`, `listContexts`, `createContext`, `deleteContext`,
  `listEnvironmentVariablesFromContext`, `addEnvironmentVariableToContext`,
  `deleteEnvironmentVariableFromContext`, `getContextRestrictions`,
  `createContextRestriction`, `deleteContextRestriction`.
- **Deploy** — `listComponents`, `getComponent`, `listComponentVersions`,
  `listEnvironments`, `getEnvironment`.
- **Insights** — `getAllInsightsBranches`, `getFlakyTests`, `getJobTimeseries`,
  `getOrgSummaryData`, `getProjectWorkflowsPageData`, `getProjectWorkflowMetrics`,
  `getProjectWorkflowRuns`, `getProjectWorkflowJobMetrics`, `getWorkflowSummary`,
  `getProjectWorkflowTestMetrics`.
- **Job** — `getJobDetails`, `getJobArtifacts`, `getTests`, `cancelJob`, `cancelJobByJobId`.
- **OIDC Token Management** — `getOrgClaims`, `patchOrgClaims`, `deleteOrgClaims`,
  `getProjectClaims`, `patchProjectClaims`, `deleteProjectClaims`.
- **Organization** — `createOrganization`, `getOrganization`, `deleteOrganization`,
  `listUrlOrbAllowListEntries`, `createUrlOrbAllowListEntry`, `removeUrlOrbAllowListEntry`.
- **Groups** — `getOrganizationGroups`, `createOrganizationGroup`, `getGroup`,
  `deleteGroup`.
- **Usage** — `createUsageExport`, `getUsageExport`.
- **Policy Management** — `getDecisionLogs`, `makeDecision`, `getDecisionSettings`,
  `setDecisionSettings`, `getDecisionLog`, `getDecisionLogPolicyBundle`, `getPolicyBundle`,
  `createPolicyBundle`, `getPolicyDocument`.
- **Pipeline** — `listPipelines`, `getPipelineById`, `getPipelineByNumber`,
  `getPipelineConfigById`, `getPipelineValuesById`, `getPipelineWorkflows`,
  `getProjectPipelines`, `getMyProjectPipelines`, `continuePipeline`, `triggerNewPipeline`,
  `triggerPipelineRun`.
- **Pipeline Definition** — `listPipelineDefinitions`, `createPipelineDefinition`,
  `getPipelineDefinition`, `updatePipelineDefinition`, `deletePipelineDefinition`.
- **Project** — `getProjectBySlug`, `deleteProjectBySlug`, `createProjectInOrg`,
  `createProject`, `createProjectLegacy`, `getProjectCheckoutKeys`,
  `createProjectCheckoutKey`, `getProjectCheckoutKey`, `deleteProjectCheckoutKey`,
  `getProjectEnvironmentVariables`, `createProjectEnvironmentVariable`,
  `getProjectEnvironmentVariable`, `deleteProjectEnvironmentVariable`, `getProjectSettings`,
  `patchProjectSettings`.
- **Rollback** — `rollbackProject`.
- **Trigger** — `listPipelineDefinitionTriggers`, `createTrigger`, `getTrigger`,
  `updateTrigger`, `deleteTrigger`.
- **Schedule** — `getScheduleById`, `getProjectSchedules`, `createSchedule`,
  `updateSchedule`, `deleteSchedule`.
- **Webhook** — `getWebhookById`, `getWebhooks`, `createWebhook`, `updateWebhook`,
  `deleteWebhook`.
- **Workflow** — `getWorkflowById`, `getWorkflowJobs`, `cancelWorkflow`, `rerunWorkflow`,
  `approveJob`.

For the exact HTTP path and query parameters, follow the method to the overload
that carries the Retrofit annotations. Some convenience overloads in the internal
`CircleCIAPIClientV2Service` interface at the end of `CircleCIAPIClientV2.kt` delegate to
a shared route. For example, `getJobArtifacts(projectSlug, jobNumber)` calls the
overload with `pageToken = null` to fetch the first page. Pass the response's
`nextPageToken` to that overload to fetch the next page when a token is present.
For `getOrganizationGroups(orgId, pageToken, limit)`, the annotated declaration
is on `CircleCIAPIClientV2Service` itself.

### Waiting for a V2 workflow on master

Use `getWorkflowById(workflowId)` for a single snapshot. To wait for a workflow
to finish on Cloud or Server, import `com.github.unhappychoice.circleci.waitForWorkflow`
and call `client.waitForWorkflow(workflowId, pollInterval, timeout)` on the V2 client.
Both durations must be positive, finite `kotlin.time.Duration` values.

The returned `Single<Workflow>` emits the first snapshot with status `success`,
`failed`, `canceled`, `error`, `unauthorized`, or `not_run`. Check
`workflow.status == "success"` before starting a dependent step. Other nonblank
statuses, including `failing` and `on_hold`, keep the wait active. A missing,
null, or blank status causes an `IllegalStateException`.

Before checking the status, `waitForWorkflow` verifies that each response's
`id` is nonblank and exactly matches `workflowId`. A missing, null, blank, or
mismatched ID stops polling with an `IllegalStateException`, even if the
status is `success`.

Subscribing schedules the first lookup immediately. Each subsequent lookup
starts after the previous request completes and `pollInterval` elapses.
The overall `timeout` includes queueing and HTTP requests. Expiry signals a
`TimeoutException`. Request errors end the wait without a retry. Disposing
the subscription stops polling without canceling the workflow.

### Triggering and continuing V2 pipelines on master

The V2 request constructors throw `IllegalArgumentException` for invalid
reference combinations or pipeline parameters before any HTTP request is sent.

- `triggerNewPipeline(projectSlug, request)` takes a `TriggerNewPipelineRequest`.
  Set `branch` or `tag`, or omit both. To use all defaults, call
  `triggerNewPipeline(projectSlug)`.
- `triggerPipelineRun(provider, organization, project, request)` takes a
  `TriggerPipelineRunRequest`. Its optional `config` and `checkout` fields each
  take a `TriggerPipelineRunRequest.Ref` with exactly one of `branch` or `tag`.
  If you supply both refs, use two branches or two tags. Their names can differ.
- `continuePipeline(request)` takes a `ContinuePipelineRequest` with a
  `continuationKey` and `configuration`.

All three requests accept an optional `parameters` map with up to 100 entries.
Keys can contain up to 128 Unicode code points and string values up to 512.
The client checks these limits again when serializing the request.
`TriggerNewPipelineRequest` and `ContinuePipelineRequest` also restrict values
to strings, booleans, and integers. For example, use `mapOf("retries" to 3)`
instead of `mapOf("retries" to 3.0)`.

### V2 pipeline numbers on master

`Pipeline.number` and the number returned by `triggerNewPipeline` are `Long`
values. `triggerPipelineRun` returns `PipelineRunResult.Created` with a nullable
`Long` number, or `PipelineRunResult.Skipped` with a message when CircleCI skips
the run.

When upgrading code that stores these numbers as `Int`, use `Long` (or
`Long?` for the optional number) to preserve values above `Int.MAX_VALUE`.
Pass the number to `getPipelineByNumber(projectSlug, pipelineNumber)`. The
`Int` overload remains available for callers with existing `Int` values.

### Reading V2 pipeline values on master

Call `getPipelineValuesById(pipelineId)` with a pipeline ID to retrieve its
values. The response is a JSON object whose top-level entries are available in
`PipelineValues.values` as a `Map<String, Any?>`. Dots are part of the key, so
a response such as `{"some.key":"some-value"}` is read with
`result.values["some.key"]`.

JSON numbers decode as `Number` and retain their precision, including integers
outside the `Long` range. Explicit null entries are retained. Use
`result.values.containsKey(key)` to distinguish a null value from a missing key.

### Creating a V2 project

Use `createProject(orgSlugOrId, CreateProjectRequest(name))` or
`createProjectInOrg(orgSlugOrId, CreateProjectRequest(name))` to create a project
and receive a `Project`. Pass an organization UUID or a slug such as `gh/my-org`.
The deprecated four-argument `createProject` overload requires `project` to
equal `request.name`. When the names match, it uses the organization endpoint
with the name from the request body. When they differ, it throws
`IllegalArgumentException` synchronously, before returning an `Observable` or
sending an HTTP request. If you have a single project name, use the two-argument
`createProject(orgSlugOrId, CreateProjectRequest(name))` overload shown above.

To keep using the project-scoped endpoint, switch to
`createProjectLegacy(provider, organization, project, request)`. It returns
`ProjectSettings` with the default advanced settings.

### Verifying webhook signatures

[`isValidSignature`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/WebhookSignatureVerifier.kt)
checks a CircleCI outbound webhook delivery against the `signing-secret` used when the
webhook was created with `CreateWebhookRequest` or `UpdateWebhookRequest`. A valid signature
authenticates the raw request body. Pass the original secret and the
`circleci-signature` header. CircleCI masks `signing_secret` in webhook API
responses (for example, `********`), and `Webhook.signingSecret` contains that mask.
See the [CircleCI API v2 webhook response](https://circleci.com/docs/api/v2/#operation/getWebhookById).

The verifier computes the HMAC-SHA256 digest of `payload` using `signingSecret`.
It parses the header's comma-separated `key=value` pairs and compares the `v1`
entry in constant time. A null, blank, or malformed header, or one with no `v1`
entry, returns `false`. Pass the exact bytes CircleCI sent, before any re-encoding.

The verifier accepts the same valid delivery on every call, so the receiver must
handle replay protection. CircleCI can deliver an event more than once. Use the
top-level JSON `id` from the verified body as a durable idempotency key. See the
[CircleCI outbound webhooks documentation](https://circleci.com/docs/guides/integration/outbound-webhooks/#communication-protocol-for-outbound-webhooks).

### Decoding webhook events

Call `decodeWebhookEvent` on the same bytes after signature verification. It
returns a `WebhookEvent.WorkflowCompleted` or `WebhookEvent.JobCompleted` with
typed resources, or `null` for an invalid payload. An unrecognized event type
returns `WebhookEvent.Unknown` with the signed ID and type. The decoder ignores
extra fields. Job events may omit `workflow`, and providers may omit
`pipeline.vcs` or `pipeline.triggerParameters`. See the [CircleCI payload reference](https://circleci.com/docs/reference/outbound-webhooks-reference/).

The receiver below uses application-provided request and database helpers.

```kotlin
import com.github.unhappychoice.circleci.WebhookEvent
import com.github.unhappychoice.circleci.decodeWebhookEvent
import com.github.unhappychoice.circleci.isValidSignature

fun receiveWebhook(request: Request): Int {
    val body = request.readRawBody()
    if (!isValidSignature(body, request.getHeader("circleci-signature"), signingSecret)) return 401
    val event = decodeWebhookEvent(body) ?: return 400
    if (event !is WebhookEvent.Completion) return 204

    database.transaction {
        if (insertEventIdIfAbsent(event.id)) {
            when (event) {
                is WebhookEvent.WorkflowCompleted -> recordWorkflow(event.workflow.id, event.workflow.status)
                is WebhookEvent.JobCompleted -> recordJob(event.job.id, event.job.status)
            }
        }
    }
    return 204
}
```

Back `insertEventIdIfAbsent` with a unique constraint on the event ID in a durable
database shared by all receiver instances. Use an atomic insert that reports whether
it inserted the row. Run the insert and the database side effects in the same
transaction. Only the delivery that inserts the ID applies the effects. Concurrent
or later deliveries return success once the ID has committed, skipping the effects.
If the transaction fails, both the insert and the effects roll back. Return a
failure so CircleCI can retry.

For effects outside the database, record the work in a transactional outbox in
the same transaction and pass the event ID as an idempotency key to a downstream
service that deduplicates retries.

## V3 (`clientV3()`)

`CircleCIAPIClientV3` covers CircleCI Cloud projects and pipeline runs. Use
`listOrganizationProjects` and `listFollowedProjects` to discover projects,
`triggerRun` to start a run, and `getRun` to read its status. Use
`listProjectRuns` for a project's runs or `listMyRuns` for the authenticated
user's runs.

### Waiting for a V3 run on master

Import [`com.github.unhappychoice.circleci.waitForRun`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/RunPolling.kt)
and call `v3.waitForRun(id, pollInterval, timeout)` with the run ID from
`triggerRun` (`created.data.id`). Both durations must be positive, finite
`kotlin.time.Duration` values.

The returned `Single<RunResponse>` emits the first response whose
`data.attributes.phase` is `ended`. An earlier response can already have a
`currentOutcome` that changes before the run ends. Check
`response.data.attributes.currentOutcome == "succeeded"` on the emitted
response before starting a dependent step.

Before checking the phase, `waitForRun` verifies that each response's
`data.id` is nonblank and exactly matches the requested run ID. A missing,
null, blank, or mismatched ID stops polling with an `IllegalStateException`,
even if the run succeeded. The same error occurs if `data` or `data.attributes`
is missing or null, or if the phase is missing, null, or blank.

Subscribing schedules the first `getRun` immediately. Each subsequent poll
starts `pollInterval` after the previous request completes. The overall
`timeout` includes queueing and HTTP requests. Expiry signals a
`TimeoutException`. Disposing the subscription stops polling without
canceling the run.

Request errors, including HTTP 404 and 429, end the wait without a retry.
See the [README example](https://github.com/circleci-tools/CircleCI/blob/master/README.md#circleci-cloud-api-v3)
for how to retry an initial 404 while a newly triggered run becomes visible.

### Discover projects and list their runs

Use `listOrganizationProjects(organizationId)` with a CircleCI organization UUID
or `listFollowedProjects()` for projects followed by the authenticated user.
Both return `Observable<ProjectListResponse>`. Each project has an `id`,
`attributes.name`, `attributes.isFollowed`, and a `references.org` entry.

```kotlin
val v3 = CircleCIAPIClient(token).clientV3()
val projects = v3.listOrganizationProjects(organizationId, pageSize = 10).blockingSingle()
projects.data.forEach { project ->
    val runs = v3.listProjectRuns(project.id, pageSize = 10).blockingSingle()
    println("${project.attributes.name}: ${runs.data.map { it.id }}")
}
val nextProjects = projects.page.next?.let { cursor ->
    v3.listOrganizationProjects(organizationId, pageSize = 10, cursor = cursor).blockingSingle()
}
```

Pass `page.next` or `page.prev` as an opaque `cursor` to the same listing method.
CircleCI accepts up to 50 projects per page. A page can contain fewer projects
than requested, so use a null `page.next` to detect the last page.
See the [CircleCI API v3 projects reference](https://circleci.com/docs/api/v3#projects).

Both run listing methods return `RunListResponse` with run summaries in
`data`. To continue a run listing, pass its own `page.next` as `cursor` to
the same method, keeping the page size and project ID, if applicable. In the
example, each project's run listing has a cursor separate from the project
listing's cursor.

### Reading VCS refs on master

Each `RunSummary` from `listProjectRuns` or `listMyRuns` exposes `branch`, `tag`,
and `revision`. The `data` returned by `getRun` and `waitForRun` exposes the same
properties. Read them to identify the branch or tag and commit revision reported
for the run. Each property is nullable and returns `null` when its value is absent
from the response.

## Coroutines

[`Coroutines.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/Coroutines.kt) adds
`suspend fun <T : Any> Observable<T>.await(): T` to await a single response value and
`suspend fun Completable.await()` to await completion without a response value. See the
README's "Coroutines on master" section for an example and cancellation semantics.

## CircleCI Server

`CircleCIServerClient` extends `CircleCIAPIClientV2`, so call V2 methods directly on
the returned client. It also exposes `downloadArtifact(artifact, consume)`, which
streams the artifact to your callback and returns the callback's result as a
`Single<T>`. Use `server()` for synchronous V2 subscriptions and `serverAsync()`
for asynchronous ones. See the [CircleCI Server examples](https://github.com/circleci-tools/CircleCI/blob/master/README.md#circleci-server-on-master)
for workflow jobs and artifact downloads.

## V1 and V1.1 (deprecated)

[`CircleCIAPIClientV1`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV1.kt)
and [`CircleCIAPIClientV1_1`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV1_1.kt)
cover legacy build operations (including cancellation and listing by project or
branch), artifacts, SSH and Heroku keys, checkout keys, environment variables,
and test metadata. For other operations in new code, check the
[V2 client](#v2-clientv2).
See the README's "Legacy SSH key creation and deletion" section for the migration
of SSH key operations.

### Trigger and rerun sunset

The routes below return HTTP 410 Gone starting **February 1, 2027**, on
CircleCI Cloud and CircleCI Server. Use API v3 on Cloud and API v2 on Server.

The sunset applies to the listed POST routes. The GET methods
`getProjectBuilds` and `getBranchBuilds` use the same paths as the build
triggers and are outside the sunset.

| Retiring operation | Legacy client methods | Cloud replacement | Server replacement |
| --- | --- | --- | --- |
| Trigger a build (project route or `/tree/{branch}`) | `triggerNewBuild`, `triggerNewBuildWithBranch` on both clients | `clientV3().triggerRun()` (`POST /api/v3/runs`) | `triggerNewPipeline(projectSlug, request)` on the Server client (`POST /api/v2/project/{project-slug}/pipeline`) |
| Trigger a pipeline (`/build`) | `CircleCIAPIClientV1_1.triggerPipeline` | `clientV3().triggerRun()` | `triggerNewPipeline(projectSlug, request)` on the Server client |
| Retry a build (`/{build-num}/retry`) | `retryBuild` on both clients | `POST /api/v3/workflows/{workflow-id}/rerun` | `rerunWorkflow()` on the Server client (`POST /api/v2/workflow/{workflow-id}/rerun`) |
| Rerun with SSH (`/{build-num}/ssh` on V1 and V1.1) | No client method for these paths | Same v3 rerun endpoint with `is_ssh_enabled: true` and job IDs in `jobs` | `rerunWorkflow()` with `RerunWorkflowRequest(enableSsh = true, jobs = listOf(jobId))` |

On Cloud, pass the pipeline definition ID as the `pipelineId` argument to
`TriggerRunRequest` when calling `triggerRun()`. Use matching branch or tag
refs for config and checkout when they use the same repository. GitHub OAuth
and Bitbucket OAuth projects also require the project UUID as the `projectId`
argument to `triggerRun()`.

On Server, pass the project slug and a `TriggerNewPipelineRequest` to
`triggerNewPipeline()`. To select a ref, set the top-level `branch` or `tag`
field. Pass any pipeline parameters in the top-level `parameters` field. See the
[CircleCI Server trigger endpoint](https://circleci.com/docs/api/v2/#operation/triggerPipeline).

For a rerun, use the workflow ID.
For an SSH rerun, also supply the IDs of the jobs to rerun. When present in a
legacy build summary, these IDs are available as `build.workflows?.workflowId`
and `build.workflows?.jobId`. The legacy
`addSSHUser` method calls `/ssh-users`, a separate route for managing SSH
permissions. The sunset applies to the V1.1 version of the `/build` route.

See the [CircleCI migration guide](https://circleci.com/docs/guides/toolkit/api-v1-migration-guide/)
for the full route list and request examples.

### Legacy project listings

Both v1 and v1.1 `getProjects()` deserialize the project listing into the shared
`Project` model. CircleCI Cloud can omit `branches` during the November 17 and
December 1, 2026 UTC brownouts and removes it on December 7, 2026. Gson reads an
omitted field as `null`, so treat it as unavailable branch data.

For organization project listings, use [`listOrganizationProjects`](#discover-projects-and-list-their-runs).
See [CircleCI's migration guidance](https://circleci.com/changelog/deprecation-of-branches-data-in-the-v1-and-v1-1-project-and-settings-apis/).

### Follow a project with V1.1

`followProject` returns `Observable<FollowProjectResponse>`. Read `followed` for the follow
status and `firstBuild?.buildNum` for the first build number, if available.

```kotlin
val result = client.followProject("github", "my-org", "my-project").blockingSingle()
println(result.followed)
result.firstBuild?.buildNum?.let { println(it) }
```

Here, `client` is a `CircleCIAPIClientV1_1`. Update explicit `Observable<Unit>`
return types and custom client overrides to `Observable<FollowProjectResponse>`.
If an existing caller still expects `Observable<Unit>`, use `.map { Unit }`
at the call site.

## Downloading artifacts

On master, list artifact metadata with the V2 client, then pass an `Artifact`
to [`CircleCIArtifactClient.downloadArtifact`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIArtifactClient.kt).
Use the `CircleCIAPIClient` facade for Cloud downloads. On Server, the
`CircleCIServerClient` returned by `server()` or `serverAsync()` supports both
listing and downloading.

`downloadArtifact` returns a `Single` that emits the callback's result. Read or
copy the stream inside the callback because the client closes it when the
callback exits. See the [README download example](https://github.com/circleci-tools/CircleCI/blob/master/README.md#download-a-v2-job-artifact)
for timeout, redirect, and authentication rules.

## Streaming V2 job results

The `workflowJobs`, `jobTests`, and `jobArtifacts` extensions work with V2 clients
for CircleCI Cloud and Server. Each subscription starts at the first page and
emits individual items in API order through a backpressure-aware `Flowable`.
The listing fetches pages sequentially and cancellation stops the scan.
Each subscription allows up to 1,000 pages by default, including the first page
and any empty pages. Pass a positive `maxPages` to override the limit. A
nonpositive limit signals `IllegalArgumentException` on subscription.

After emitting a page's items, the stream completes if the response has no
continuation token. If the token has already appeared in the same subscription,
the stream signals `IllegalStateException` without requesting another page. A
continuation token on the last allowed page also signals
`IllegalStateException`. Both errors can occur even when the subscriber
requested exactly the items already emitted. Within the page budget, the
stream follows a new continuation token only when there is outstanding item
demand.

Use `firstElement()` after filtering to stop at the first matching artifact.

```kotlin
import com.github.unhappychoice.circleci.jobArtifacts

val artifact = client.jobArtifacts("gh/my-org/my-project", "123")
    .filter { it.path == "reports/junit.xml" }
    .firstElement()
    .blockingGet()
    ?: error("Artifact not found")
```

Use `concatMap` with a prefetch of one to scan each job's test results in
workflow order. Jobs without a project slug or job number, such as approval
jobs, have no job test listing.

```kotlin
import com.github.unhappychoice.circleci.jobTests
import com.github.unhappychoice.circleci.workflowJobs
import io.reactivex.rxjava3.core.Flowable

client.workflowJobs(workflowId)
    .concatMap({ job ->
        val slug = job.projectSlug
        val number = job.jobNumber
        if (slug != null && number != null) {
            client.jobTests(slug, number.toString())
        } else {
            Flowable.empty()
        }
    }, 1)
    .blockingForEach { test ->
        println("${test.classname}.${test.name}: ${test.result}")
    }
```
