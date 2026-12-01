# Usage and API Reference

See the [README](../README.md) for runnable examples (quick start, asynchronous calls,
API v3 runs, artifact downloads, CircleCI Server) and [Getting Started](getting-started.md)
for a longer walkthrough that looks up a project, triggers a pipeline, and reads back its
workflows. This page indexes what each client exposes so you can find the right method
before reading its Retrofit declaration.

## Entry points

[`CircleCIAPIClient(token)`](../src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClient.kt)
and `CircleCIAPIClient.async(token)` construct every client below for CircleCI Cloud.
`CircleCIAPIClient.server(token, instanceUrl)` and `.serverAsync(token, instanceUrl)`
return a [`CircleCIServerClient`](../src/main/kotlin/com/github/unhappychoice/circleci/CircleCIServerClient.kt)
for the specified instance.

- `clientV2()` — [`CircleCIAPIClientV2`](../src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV2.kt), the current API.
- `clientV3()` — [`CircleCIAPIClientV3`](../src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV3.kt), triggering and polling pipeline runs.
- `client()` and `client1_1()` / `clinet1_1()` — deprecated V1 and V1.1 clients, kept for existing callers.

Request bodies live under `v1/request`, `v2/request`, and `v3/request`; responses live
under the matching `v1/response`, `v2/response`, and `v3/response` packages.

## V2 (`clientV2()`)

`CircleCIAPIClientV2.kt` groups its methods with comments by resource. Each group maps to
the CircleCI API v2 resource of the same name:

- **User** — `getMe`, `getUser`, `getCollaborations`.
- **Context** — create, list, and delete contexts, their environment variables, and their restrictions.
- **Deploy** — list and get deploy components, component versions, and environments.
- **Insights** — branches, flaky tests, job and workflow metrics, workflow runs, workflow and test summaries.
- **Job** — job details, artifacts, tests, and cancellation.
- **OIDC Token Management** — get, patch, and delete organization and project OIDC claims.
- **Organization** — create, get, and delete organizations, and manage their orb allow list.
- **Groups** — list, create, get, and delete organization groups.
- **Usage** — create and fetch usage export jobs.
- **Policy Management** — decision logs and settings, policy bundles, and policy documents.
- **Pipeline** — list, get, trigger, and continue pipelines; read their config, values, and workflows.
- **Pipeline Definition** — list, create, get, update, and delete pipeline definitions and their triggers.
- **Project** — create, get, and delete projects; manage their checkout keys, environment variables, and settings.
- **Rollback** — roll back a deployed component to a previous version.
- **Trigger** — list, create, get, update, and delete pipeline definition triggers.
- **Schedule** — get, list, create, update, and delete project schedules.
- **Webhook** — get, list, create, update, and delete webhooks.
- **Workflow** — get a workflow, list its jobs, cancel or rerun it, and approve a job.

Read the method's Retrofit annotations in the source file for its exact path, query
parameters, and request/response types.

### V2 pipeline numbers on master

`Pipeline.number` and the number returned by `triggerNewPipeline` are `Long`
values. `triggerPipelineRun` returns `PipelineRunResult.Created` with a nullable
`Long` number, or `PipelineRunResult.Skipped` with a message when CircleCI skips
the run.

When upgrading code that stores these numbers as `Int`, use `Long` (or
`Long?` for the optional number) to preserve values above `Int.MAX_VALUE`.
Pass the number to `getPipelineByNumber(projectSlug, pipelineNumber)`. The
`Int` overload remains available for callers with existing `Int` values.

### Creating a V2 project

Use `createProject(orgSlugOrId, CreateProjectRequest(name))` or
`createProjectInOrg(orgSlugOrId, CreateProjectRequest(name))` to create a project
and receive a `Project`. Pass an organization UUID or a slug such as `gh/my-org`.
The deprecated four-argument `createProject` overload now also uses the organization
endpoint, which takes the project name from the request body.

To keep using the project-scoped endpoint, switch to
`createProjectLegacy(provider, organization, project, request)`. It returns
`ProjectSettings` with the default advanced settings.

### Verifying webhook signatures

[`isValidSignature`](../src/main/kotlin/com/github/unhappychoice/circleci/WebhookSignatureVerifier.kt)
checks a CircleCI outbound webhook delivery against the `signing-secret` used when the
webhook was created with `CreateWebhookRequest` or `UpdateWebhookRequest`. Pass the raw
request body bytes and the `circleci-signature` header CircleCI sends with each delivery:

```kotlin
import com.github.unhappychoice.circleci.isValidSignature

val valid = isValidSignature(requestBody, request.getHeader("circleci-signature"), signingSecret)
```

It recomputes the HMAC-SHA256 digest of `payload` keyed by `signingSecret`, parses the
header's comma-separated `key=value` pairs, and compares the `v1` entry in constant time.
A null, blank, or malformed header, or one with no `v1` entry, returns `false` rather than
throwing. `payload` must be the exact bytes CircleCI sent, before any re-encoding.

## V3 (`clientV3()`)

`CircleCIAPIClientV3` covers CircleCI Cloud pipeline runs: `triggerRun`, `getRun`,
`listProjectRuns`, and `listMyRuns`. The
[`waitForRun`](../src/main/kotlin/com/github/unhappychoice/circleci/RunPolling.kt)
extension polls `getRun` until a run ends; see the README's "CircleCI Cloud API v3"
section for its polling and concurrency behavior.

## Coroutines

[`Coroutines.kt`](../src/main/kotlin/com/github/unhappychoice/circleci/Coroutines.kt) adds
`suspend fun <T : Any> Observable<T>.await(): T` and `suspend fun Completable.await()`
extension functions, additive to the RxJava3 API returned by every client method. See the
README's "Coroutines on master" section for an example and cancellation semantics.

## CircleCI Server

`CircleCIServerClient` extends `CircleCIAPIClientV2`, so call V2 methods directly on
the returned client. It also exposes `downloadArtifact(artifact, consume)`, which
streams the artifact to your callback and returns the callback's result as a
`Single<T>`. Use `server()` for synchronous V2 subscriptions and `serverAsync()`
for asynchronous ones. See the [CircleCI Server examples](../README.md#circleci-server-on-master)
for workflow jobs and artifact downloads.

## V1 and V1.1 (deprecated)

[`CircleCIAPIClientV1`](../src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV1.kt)
and [`CircleCIAPIClientV1_1`](../src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV1_1.kt)
cover legacy builds (trigger, retry, cancel, list by project or branch), artifacts, SSH
and Heroku keys, checkout keys, environment variables, test metadata, and legacy
pipeline triggering. See the README's "Legacy SSH key creation" section for that migration.

### Trigger and rerun endpoint sunset

Starting **February 1, 2027**, the nine legacy POST routes below return **HTTP 410 Gone**
on CircleCI Cloud and CircleCI Server. Use API v3 on Cloud or API v2 on Server.
API v2 is also available on Cloud. See the [CircleCI migration guide](https://circleci.com/docs/guides/toolkit/api-v1-migration-guide/)
for request bodies and migration steps.

Each path in the table uses the project prefix for its API version.

- V1: `/api/v1/project/{username}/{project}`
- V1.1: `/api/v1.1/project/{vcs-type}/{username}/{project}`

| API | POST path after project prefix | Legacy Kotlin method | Replacement |
| --- | --- | --- | --- |
| V1 and V1.1 | `/` | `triggerNewBuild` | Trigger a pipeline run |
| V1 and V1.1 | `/tree/{branch}` | `triggerNewBuildWithBranch` | Trigger a pipeline run |
| V1.1 | `/build` | `triggerPipeline` | Trigger a pipeline run |
| V1 and V1.1 | `/{build-num}/retry` | `retryBuild` | Rerun a workflow |
| V1 and V1.1 | `/{build-num}/ssh` | Direct HTTP call | Rerun a workflow with SSH |

- **Trigger a pipeline run.** On Cloud, use `clientV3().triggerRun(...)`
  (`POST /api/v3/runs`). On Server, use `server(...).triggerPipelineRun(...)`
  (`POST /api/v2/project/{provider}/{organization}/{project}/pipeline/run`).
  Supply the pipeline definition ID and put the branch or tag in the request body.
- **Rerun a workflow.** On Cloud, call `POST /api/v3/workflows/{workflow-id}/rerun`
  directly or use API v2. On Server, use `server(...).rerunWorkflow(...)`
  (`POST /api/v2/workflow/{workflow-id}/rerun`). Supply the workflow ID.
- **Rerun a workflow with SSH.** Use the same workflow rerun route with a `jobs`
  array containing the job IDs. For API v3, set `is_ssh_enabled` to `true`.
  For API v2, set `enable_ssh` to `true`.

## Downloading artifacts

[`CircleCIAPIClient.downloadArtifact`](../src/main/kotlin/com/github/unhappychoice/circleci/ArtifactDownloader.kt)
streams a V2 `Artifact` to a callback. See the README's "Download a V2 job
artifact" section for pagination and the redirect and authentication rules it follows.
