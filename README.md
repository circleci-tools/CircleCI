# CircleCI

[![](https://jitpack.io/v/circleci-tools/circleci.svg)](https://jitpack.io/#circleci-tools/circleci)
[![CI](https://github.com/circleci-tools/CircleCI/actions/workflows/ci.yml/badge.svg)](https://github.com/circleci-tools/CircleCI/actions/workflows/ci.yml)
[![codecov](https://codecov.io/gh/circleci-tools/circleci/branch/master/graph/badge.svg)](https://codecov.io/gh/circleci-tools/circleci)
[![Libraries.io dependency status for GitHub repo](https://img.shields.io/librariesio/github/circleci-tools/CircleCI.svg)](https://libraries.io/github/circleci-tools/CircleCI)
![GitHub](https://img.shields.io/github/license/circleci-tools/CircleCI.svg)

This is [CircleCI](https://circleci.com) API Client for Kotlin.

The master branch uses RxJava 3 types from `io.reactivex.rxjava3.core`. Most calls
that return a value use `Observable`, while `downloadArtifact`, `waitForRun`, and
`waitForWorkflow` return `Single`. Calls that only signal completion return `Completable`.
Version `2.1.2`, used below, returns RxJava 2 observables. When upgrading to a version
that uses RxJava 3, update your imports and reactive integrations to RxJava 3.

## Features

- Trigger pipelines, inspect workflows and jobs, and retrieve job artifacts and
  test results with the CircleCI API v2 client.
- Manage context environment variables and restrictions, and query workflow
  and job metrics through Insights.
- On master, trigger and list CircleCI Cloud API v3 runs and poll for completion.
- On master, connect to an HTTPS CircleCI Server instance with the API v2 client.
- On master, use the library's `await()` extensions for `Observable` and `Completable`,
  and [`kotlinx-coroutines-rx3` for `Single`](#awaiting-single-results).

## Quick start

Use JDK 21 and add the [installation dependencies](#installation) to your Kotlin/JVM Gradle project.
Set `CIRCLECI_TOKEN` to your CircleCI Cloud personal API token, then run the following in your Kotlin application to print the authenticated user's login.

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClient

fun main() {
    val token = requireNotNull(System.getenv("CIRCLECI_TOKEN")) {
        "Set CIRCLECI_TOKEN to your CircleCI personal API token."
    }
    val user = CircleCIAPIClient(token).clientV2().getMe().blockingFirst()
    println(user.login)
}
```

With the public `CircleCIAPIClient(token)` constructor, `clientV2()` sends requests to
CircleCI Cloud (`https://circleci.com/api/v2/`). The `CircleCIAPIClient.async(token)` factory
on master uses the same URL.
For example, `getMe()` sends the supplied token to `https://circleci.com/api/v2/me`.

## Configuration

Pass the personal API token to `CircleCIAPIClient(token)` for CircleCI Cloud.
On master, pass the instance's token and HTTPS origin to `server(token, instanceUrl)`
for [CircleCI Server](#circleci-server-on-master). Use `async` or `serverAsync`
on master to make asynchronous HTTP calls.

The examples read `CIRCLECI_TOKEN` and, for Server, `CIRCLECI_SERVER_URL` from
the application's environment. The library takes these values as arguments,
so the application can supply them from its own configuration.

## Asynchronous calls on master

When using a build from the master branch, use the same `token` from the quick start:

```kotlin
val client = CircleCIAPIClient.async(token).clientV2()
client.getMe().subscribe(
    { user -> println(user.login) },
    { error -> error.printStackTrace() },
)
```

With `CircleCIAPIClient.async(token)`, `subscribe()` returns without waiting for the HTTP response.
Keep the application running until the success or error callback executes.
Use `CircleCIAPIClient(token)` for synchronous subscriptions.

Each async client prepares up to five requests concurrently across all API versions.
By default, up to 256 subscriptions can wait for preparation and a separate 256
prepared calls can wait for HTTP admission across all hosts. Set `maxPendingCalls`
on `async` or `serverAsync` to change both queue limits, for example
`CircleCIAPIClient.async(token, maxPendingCalls = 64)`. A limit of zero disables
waiting at either stage. If either queue is full and the call cannot start
immediately, the subscription receives an `AsyncCallOverloadException`.
Disposing a queued subscription frees its pending slot.
Before subscribing to Retrofit, async calls reserve a disposal slot so that
cancelling a call can return even if request encoding blocks cleanup. Across
clients, eight workers handle disposal and up to 528 calls can hold slots,
including calls waiting for cleanup. If no slot is available, the call fails
with `RejectedExecutionException` before starting the HTTP request.

Keep overload error handlers short. If all five shared rejection workers are
busy, a rejected subscription can run its error handler on the subscribing
thread before `subscribe()` returns. The client also rejects new subscriptions
while HTTP admission errors are waiting for delivery.

Async API calls, artifact downloads, and polling waits each have a separate
notification pool shared across clients. Each pool runs up to 16 callbacks
concurrently and reserves space for up to 528 subscriptions, including work
in progress. With all workers blocked, up to 512 more results can wait.
When no reservation is available, a new subscription receives a
`RejectedExecutionException` on the subscribing thread before work starts.
Disposing a waiting subscription frees its reservation. A running callback
holds its reservation until it returns. Avoid blocking a callback on another
result from the same pool, since all workers could be waiting for each other.

### CircleCI Cloud API v3

Use a personal API token and a pipeline definition ID to trigger a run and wait
for it to finish before starting a dependent step. Use `getRun(id)` for a single
status snapshot. For projects using the GitHub App integration, you can omit
`projectId` as shown below.

Use a CircleCI build from master and add Retrofit from Maven Central to your
application's Gradle dependencies. The example imports `retrofit2.HttpException`,
which the CircleCI library does not expose on the consumer's compile classpath.
Exclude Retrofit's OkHttp dependency to use the OkHttp version supplied by CircleCI.

```groovy
dependencies {
    implementation('com.squareup.retrofit2:retrofit:3.0.0') {
        exclude group: 'com.squareup.okhttp3', module: 'okhttp'
    }
}
```

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClient
import com.github.unhappychoice.circleci.CircleCIAPIClientV3
import com.github.unhappychoice.circleci.v3.request.TriggerRunRequest
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.waitForRun
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.NANOSECONDS
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

fun awaitRunVisibility(
    client: CircleCIAPIClientV3,
    runId: String,
    retryDelay: Duration = 2.seconds,
): RunResponse {
    repeat(4) {
        try {
            return client.getRun(runId).blockingSingle()
        } catch (error: HttpException) {
            if (error.code() != 404) throw error
            Thread.sleep(retryDelay.inWholeMilliseconds)
        }
    }
    return client.getRun(runId).blockingSingle()
}

fun awaitRunCompletion(
    client: CircleCIAPIClientV3,
    runId: String,
    firstStatus: RunResponse,
    pollInterval: Duration,
    timeout: Duration,
): RunResponse {
    val actualId: String? = firstStatus.data.id
    check(!actualId.isNullOrBlank()) { "Run $runId response must contain a non-blank ID" }
    check(actualId == runId) { "Run $runId response contained a different ID: $actualId" }
    if (firstStatus.data.attributes.phase == "ended") return firstStatus
    return client.waitForRun(runId, pollInterval, timeout)
        .delaySubscription(pollInterval.inWholeNanoseconds, NANOSECONDS)
        .blockingGet()
}

val v3 = CircleCIAPIClient("your-api-token").clientV3()
val created = v3.triggerRun(TriggerRunRequest(pipelineId = "your-pipeline-definition-id")).blockingSingle()
val firstStatus = awaitRunVisibility(v3, created.data.id)
val run = awaitRunCompletion(v3, created.data.id, firstStatus, pollInterval = 5.seconds, timeout = 20.minutes).data
check(run.attributes.currentOutcome == "succeeded") {
    "Run ${run.id} ended with outcome ${run.attributes.currentOutcome}"
}
```

CircleCI can return HTTP 404 while a newly triggered run becomes visible. The
example makes up to five lookups, waiting two seconds after each retryable 404.
If all five lookups return 404, the last error is propagated. Other errors are
propagated immediately. The first successful lookup counts as the first status
observation. The example stops with an error if the response ID is missing,
blank, or different from the triggered run ID. If the IDs match and the phase
is `ended`, the example uses the response immediately. Otherwise,
it waits one polling interval before subscribing to `waitForRun` and starting
its timeout. See the [CircleCI migration guide](https://circleci.com/docs/guides/toolkit/api-v1-migration-guide/#get-the-build-number-url-and-status-with-api-v3).

For GitHub OAuth and Bitbucket OAuth projects, replace the `val created` line
with the call below. Pass the UUID of the CircleCI project that owns the
pipeline definition. `triggerRun` sends it as `filter[project_id]`, which CircleCI
requires to resolve the definition. Omitting it returns HTTP 404. See the
[CircleCI migration guide](https://circleci.com/docs/guides/toolkit/api-v1-migration-guide/#2-replace-your-trigger-calls).

```kotlin
val created = v3.triggerRun(
    TriggerRunRequest(pipelineId = "your-pipeline-definition-id"),
    projectId = "your-project-uuid",
).blockingSingle()
```

`waitForRun` returns a `Single` that schedules its first poll on subscription, then
waits for the configured interval after each response. It returns the first
response whose phase is `ended`, even if an earlier response had a
`currentOutcome`. A later rerun can change the observed outcome.

Across all clients, `waitForRun` and `waitForWorkflow` share eight workers and
256 pending slots to create and subscribe to lookups. Synchronous HTTP requests
use a separate pool with the same limits. If either queue is full, the `Single` emits
a `RejectedExecutionException` without sending the request. Disposing a queued
wait or reaching its deadline frees its slot. The timeout covers the full wait,
including time spent queued, awaiting approval, or fetching status. It emits a
`TimeoutException` when the deadline
expires. Request errors, including HTTP 429, terminate the wait immediately if
they arrive before the deadline.
Dispose the subscription to stop polling. The CircleCI run itself continues
independently. Run and workflow waits share a separate pool of eight disposal
workers. Each wait reserves one of 528 slots until it terminates or its cleanup
finishes. Additional waits fail with `RejectedExecutionException` while all
slots are reserved.

Poll admission and queue rejection delivery each use four workers and 128
pending slots. The rejection workers are shared with artifact downloads.
When either pool fills, the submitting thread can run that stage inline, so a
blocking error handler can delay subscription. The poll timer retries busy
admission without running callbacks. Download and HTTP poll workers wait for
queue space instead of running rejection callbacks. A poll admission worker
runs nested admission inline so it can retry from a blocking error handler.
If a rejection worker subscribes to another poll and the poll queue is full,
the thread that detects the rejection delivers it inline so a blocking retry
can finish.

When a custom V3 client decorator defers its delegate call to another scheduler
and reconstructs the run ID, use `forwardRunPoll` to carry the current poll's
deadline and admission limits. Pass the scheduler to the helper so it resolves
the poll for each subscription, including when the decorator reuses a cold source:

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClientV3
import com.github.unhappychoice.circleci.forwardRunPoll
import io.reactivex.rxjava3.schedulers.Schedulers

fun decorate(delegate: CircleCIAPIClientV3): CircleCIAPIClientV3 =
    object : CircleCIAPIClientV3 by delegate {
        override fun getRun(id: String) =
            forwardRunPoll(id, Schedulers.io()) { delegate.getRun(String(id.toCharArray())) }
    }
```

During polling, `forwardRunPoll` limits concurrent subscriptions on
`Schedulers.io()` to four. Additional subscriptions use the bounded poll
admission pool and can run inline when it fills. The limit applies until
subscription returns, including any inline rejection callback.

Read the owning project UUID from `created.data.references?.project?.id` in the
creation response. List recent runs for a project using its UUID, or call
`listMyRuns()` for runs triggered by the authenticated user across projects.
Both methods accept an optional `pageSize` (up to 20) and an opaque `cursor`.
Pass `page.next` back to the same
method to fetch the next page. A null `page.next` marks the last page.

```kotlin
val projectId = "your-project-uuid"
val firstPage = v3.listProjectRuns(projectId, pageSize = 10).blockingSingle()
firstPage.data.forEach { summary ->
    println("${summary.id}: ${summary.attributes.phase} (${summary.branch})")
}

firstPage.data.firstOrNull()?.let { selected ->
    println("${selected.id}: ${selected.attributes.currentOutcome}")
}

val nextPage = firstPage.page.next?.let { cursor ->
    v3.listProjectRuns(projectId, pageSize = 10, cursor = cursor).blockingSingle()
}
```

### Download a V2 job artifact

Use a [build from master](#build-from-source) for this example. Version `2.1.2`
can list artifact metadata with `getJobArtifacts(projectSlug, jobNumber)`, but
does not include `jobArtifacts` or `downloadArtifact`.

The [`jobArtifacts` extension](docs/usage.md#streaming-v2-job-results) returns a
`Flowable<Artifact>` that follows continuation tokens. Here, `firstElement()`
stops the listing at the first matching path, then `downloadArtifact` streams
the file to disk.

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClient
import com.github.unhappychoice.circleci.jobArtifacts
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

val api = CircleCIAPIClient(token)
val artifact = api.clientV2().jobArtifacts("gh/my-org/my-project", "123")
    .filter { it.path == "reports/junit.xml" }
    .firstElement()
    .blockingGet()
    ?: error("reports/junit.xml not found in any artifact page")

api.downloadArtifact(artifact) { input ->
    Files.newOutputStream(Path.of("junit.xml"), CREATE_NEW, WRITE).use { output ->
        input.copyTo(output)
    }
}.blockingGet()
```

The download fails if `junit.xml` already exists, including when it is a symbolic link.

For suspend code, see [Awaiting Single results](#awaiting-single-results) for the
dependency, import, and shared download example for Cloud and Server.

The download starts on subscription and runs the callback on workers shared by all
`downloadArtifact` calls, limited to eight concurrent downloads. The shared queue holds
up to 256 pending top-level downloads. A subscription to a full queue receives a
`RejectedExecutionException`. A download subscribed to directly on a
download worker runs inline and uses an additional slot. If all eight slots are in
use, the nested download fails without waiting for a slot.
Read or copy the stream within the callback. The client closes the response when
the callback exits, including on failure. The artifact notification pool delivers download
results and errors, including nested slot failures. Full-queue errors use the
shared rejection workers described above and can run on the subscribing
thread when all four workers and 128 pending slots are busy. If a rejection
worker retries a download and the download queue is still full, that worker
delivers the new rejection inline so a blocking retry can finish.
Disposing a queued download removes it from the queue without starting it. Disposing an
active download cancels the HTTP call and interrupts pending network reads.

Each artifact HTTP call has a five-minute timeout that starts when the download
gets a slot and covers redirects and response body reads. If the timeout expires,
the client cancels the call and pending reads fail with an I/O error. For large
artifacts, pass a longer `java.time.Duration` when creating the client. For example,
use `CircleCIAPIClient(token, Duration.ofMinutes(20))` for Cloud or
`CircleCIAPIClient.server(token, instanceUrl, Duration.ofMinutes(20))` for Server.
The `async` and `serverAsync` factories accept the same timeout option.

Downloads require HTTPS. For CircleCI Cloud, the client sends `Circle-Token` to
`circleci.com`, `dl.circleci.com`, and subdomains of `circle-artifacts.com` on port 443.
For CircleCI Server, the client sends the instance token only to the configured
Server origin. For both Cloud and Server, the client keeps the token on same-origin
redirects and drops it when the origin changes. Artifact downloads can follow
redirects to another HTTPS origin that meets the destination rules below.
This supports storage redirects such as the [S3 redirects described by CircleCI](https://circleci.com/docs/guides/security/security/).

Artifact downloads use direct connections and require public IP addresses on the
initial request and every redirect. The configured CircleCI Server origin can
use private addresses. To allow a private artifact store, pass its HTTPS origin
through `privateArtifactOrigins` when constructing a client:

```kotlin
val api = CircleCIAPIClient.server(
    token,
    instanceUrl,
    privateArtifactOrigins = setOf("https://artifacts.internal.example:8443"),
)
```

The allowlist matches the scheme, hostname, and port of each destination.
It is also available on the Cloud constructor and the `async` and `serverAsync`
factories. Token forwarding follows the same rules described above.

### Coroutines on master

The [`await()`](src/main/kotlin/com/github/unhappychoice/circleci/Coroutines.kt)
extensions let `suspend` code call the client directly. For calls that return an
`Observable<T>`, `await()` returns the single item, like `blockingSingle()`. For calls
that return a `Completable`, such as `addSshKey` on the legacy clients, `await()`
waits for completion without returning a response value, like `blockingAwait()`.

With the default synchronous client, each blocking HTTP call occupies a worker in a
shared pool of eight until it returns. Both `await()` extensions share a queue of up to
256 pending subscriptions. When the queue is full, additional calls fail immediately
with `RejectedExecutionException` without blocking the calling coroutine's dispatcher.
Cancelling a queued call frees its slot immediately. If a worker is still subscribing,
cancellation interrupts it so that interruptible RxJava operators can exit. A nested `await()`
called on an await worker subscribes inline. Calling `await()`
directly on an asynchronous client result enqueues the call with OkHttp without using
the worker pool. Sources produced by RxJava operators use the shared pool.
Cancelling the calling coroutine schedules disposal of the underlying subscription
to cancel the in-flight HTTP call. Direct async calls use the async client's disposal
pool. Other awaits share eight disposal workers and 528 slots across both extensions.
Each slot stays reserved until termination or completion of cleanup. If all slots
are reserved, `await()` throws `RejectedExecutionException` before subscribing upstream.

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClient
import com.github.unhappychoice.circleci.await

suspend fun printLogin(token: String) {
    val user = CircleCIAPIClient.async(token).clientV2().getMe().await()
    println(user.login)
}
```

#### Awaiting Single results

`downloadArtifact` (Cloud and Server) and `waitForRun` return an RxJava 3
`Single<T>`. To await a `Single<T>`, add `kotlinx-coroutines-rx3` to your
application's Gradle dependencies alongside a CircleCI build from master and
import `kotlinx.coroutines.rx3.await`.
Resolve CircleCI from JitPack and the coroutine dependency from Maven Central.

```groovy
dependencies {
    implementation 'com.github.circleci-tools:circleci:master-SNAPSHOT'
    implementation 'org.jetbrains.kotlinx:kotlinx-coroutines-rx3:1.11.0'
}
```

The same helper accepts a Cloud `CircleCIAPIClient` or a `CircleCIServerClient`
returned by `server` or `serverAsync`. Both implement `CircleCIArtifactClient`.

```kotlin
import com.github.unhappychoice.circleci.CircleCIArtifactClient
import com.github.unhappychoice.circleci.v2.response.Artifact
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import kotlinx.coroutines.rx3.await

suspend fun downloadArtifact(client: CircleCIArtifactClient, artifact: Artifact, destination: Path): Long =
    client.downloadArtifact(artifact) { input ->
        Files.newOutputStream(destination, CREATE_NEW, WRITE).use { output ->
            input.copyTo(output)
        }
    }.await()
```

The download fails if the destination already exists, including when it is a symbolic link.

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClientV3
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.waitForRun
import kotlinx.coroutines.rx3.await
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

suspend fun awaitRun(client: CircleCIAPIClientV3, runId: String): RunResponse =
    client.waitForRun(runId, pollInterval = 5.seconds, timeout = 20.minutes).await()
```

### Legacy SSH key creation and deletion

The V1 and V1.1 `addSshKey` and `deleteSshKey` methods return an RxJava 3
`Completable`. Use `await()` in coroutines, `blockingAwait()`, or a completion
callback to handle success. The methods complete when CircleCI returns a
successful HTTP response, including an empty response. HTTP failures still reach
the error handler. Update explicit return types and custom client overrides to
`Completable` from `Observable<SSHKey>` for `addSshKey` and `Observable<Unit>`
for `deleteSshKey`.

### Legacy Heroku key creation

The V1 and V1.1 `addHerokuKey` methods now return an RxJava 3 `Completable`.
Successful responses, including empty HTTP 200 and HTTP 204, signal completion.
HTTP failures still reach the error handler. Update explicit return types and
custom client overrides from `Observable<Unit>` to `Completable`. Replace
`blockingSingle()` with `blockingAwait()` and item callbacks with completion
callbacks. Coroutine callers can continue to use `await()`.

### Legacy project deletions

In V1 and V1.1, `deleteCache`, `deleteCheckoutKey`, and
`deleteEnvironmentVariable` now return an RxJava 3 `Completable` instead of
`Observable<Unit>`. Successful responses complete even when the body is empty
(HTTP 200 or 204), and unsuccessful responses are delivered as HTTP errors.

Replace `blockingSingle()` with `blockingAwait()` and use a completion callback
in place of an item callback when subscribing. Coroutine callers can continue
to use `await()`. Update explicit return types and custom client overrides to
`Completable`.

### V2 context environment variables

`addEnvironmentVariableToContext` returns `Observable<ContextEnvironmentVariableUpdateResult>`.
Update explicit return types and custom client overrides to use this type. A successful
response contains either variable metadata or an acknowledgment message.

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClientV2
import com.github.unhappychoice.circleci.v2.request.AddEnvironmentVariableRequest
import com.github.unhappychoice.circleci.v2.response.ContextEnvironmentVariableUpdateResult

fun updateContextVariable(client: CircleCIAPIClientV2, contextId: String, value: String) {
    val result = client.addEnvironmentVariableToContext(
        contextId, "POSTGRES_USER", AddEnvironmentVariableRequest(value)
    ).blockingSingle()

    when (result) {
        is ContextEnvironmentVariableUpdateResult.Metadata -> {
            val variable = result.environmentVariable
            println("${variable.variable} in ${variable.contextId}")
            println("Created ${variable.createdAt}, updated ${variable.updatedAt}")
        }
        is ContextEnvironmentVariableUpdateResult.Acknowledgment -> println(result.message)
    }
}
```

Both metadata timestamps are `OffsetDateTime` values.

### V2 context restrictions

`getContextRestrictions` returns a `ContextProjectRestrictionsList`. Its `items` list is
empty when the response omits it. Replace map casts and key lookups with the nullable
`ContextRestriction` properties `id`, `contextId`, `restrictionType`, `restrictionValue`,
and `name`. Use `nextPageToken` to retrieve the next page.

The following example collects project IDs from project restrictions that include a value.

```kotlin
val projectIds = result.items
    .filter { it.restrictionType == "project" }
    .mapNotNull { it.restrictionValue }
```

## CircleCI Server on master

Set `CIRCLECI_SERVER_URL` to the instance's HTTPS origin (for example,
`https://ci.example.com:8443`) and `CIRCLECI_TOKEN` to a personal API token issued by
that instance.

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClient

val instanceUrl = requireNotNull(System.getenv("CIRCLECI_SERVER_URL"))
val token = requireNotNull(System.getenv("CIRCLECI_TOKEN"))
val client = CircleCIAPIClient.server(token, instanceUrl)
val jobs = client.getWorkflowJobs("your-workflow-id").blockingSingle()
println(jobs.items)
```

Use `CircleCIAPIClient.serverAsync(token, instanceUrl)` for asynchronous subscriptions.
Both factories return a `CircleCIServerClient`, a V2 client that also exposes
`downloadArtifact` bound to the same instance token and origin, and send requests
under `/api/v2/`. The instance URL accepts an optional port and trailing slash.
Reverse-proxy path prefixes are unsupported. V2 API calls follow redirects only
within the same HTTPS origin and stop at a cross-origin redirect.
See [artifact downloads](#download-a-v2-job-artifact) for the destination and token rules
used by `downloadArtifact`.

To gate a release on a known workflow ID, wait for the workflow and proceed only
after it succeeds.

```kotlin
import com.github.unhappychoice.circleci.waitForWorkflow
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

val workflow = client.waitForWorkflow("your-workflow-id", pollInterval = 5.seconds, timeout = 20.minutes)
    .blockingGet()
check(workflow.status == "success") { "Release blocked: workflow ${workflow.id} ended with ${workflow.status}" }
```

The same extension works with `clientV2()` on Cloud. It returns the snapshot for
`success`, `failed`, `canceled`, `error`, `unauthorized`, or `not_run`. Other
statuses, including `failing`, `on_hold`, and unrecognized statuses, keep polling
until a terminal status or the overall timeout. Timeout emits a
`TimeoutException`, and disposing the subscription stops polling.

Use the Server client from the setup above to find the report across artifact pages.

```kotlin
import com.github.unhappychoice.circleci.jobArtifacts
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

val artifact = client.jobArtifacts("gh/my-org/my-project", "123")
    .filter { it.path == "reports/junit.xml" }
    .firstElement()
    .blockingGet()
    ?: error("reports/junit.xml not found in any artifact page")

client.downloadArtifact(artifact) { input ->
    Files.newOutputStream(Path.of("junit.xml"), CREATE_NEW, WRITE).use { output ->
        input.copyTo(output)
    }
}.blockingGet()
```

The download fails if `junit.xml` already exists, including when it is a symbolic link.

For a suspend download, use the same [`Single.await()` dependency and import](#awaiting-single-results).

The [CircleCI Server automation guide](https://circleci.com/docs/guides/server/orchestrate/analyze-pipelines-during-an-incident/)
documents listing workflow jobs and getting job details. This library tests those
two endpoints against a local HTTPS mock. Compatibility with live CircleCI Server
versions and other V2 endpoints is unverified.

## Installation

### JitPack

Version `2.1.2` requires JDK 21. Add RxJava 2 explicitly because the release
exposes its types without declaring it as a compile dependency.

```groovy
kotlin {
    jvmToolchain(21)
}
repositories {
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
}
dependencies {
    implementation 'com.github.circleci-tools:circleci:2.1.2'
    implementation 'io.reactivex.rxjava2:rxjava:2.2.21'
}
```

### Build from source

To use the RxJava 3 build from `master`, clone this repository and run the
Gradle wrapper from its root with JDK 21:

```sh
./gradlew publishToMavenLocal currentVersion
```

In your Kotlin/JVM application, configure the JDK 21 toolchain and add the
local publication using the version reported by `currentVersion`:

```groovy
kotlin {
    jvmToolchain(21)
}
repositories {
    mavenLocal()
    mavenCentral()
}
dependencies {
    implementation 'com.github.circleci-tools:circleci:<version>'
}
```

## Documentation

See [Getting Started](docs/getting-started.md) for a deeper walkthrough from
installation through triggering a pipeline and reading back its workflows,
[Usage and API Reference](docs/usage.md) for an index of every client's methods
grouped by resource, and [Architecture](docs/architecture.md) for how a request
flows through the library.

## Troubleshooting

See [Troubleshooting](docs/troubleshooting.md) for token errors, CircleCI
Server URLs, and RxJava version differences.

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for notable changes per release.

## License

[MIT License](./LICENSE)
