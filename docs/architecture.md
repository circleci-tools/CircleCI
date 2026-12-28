# Architecture

Start with [`CircleCIAPIClient.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClient.kt).
It takes an API token and creates Retrofit services for the versioned paths
under `https://circleci.com/api/`. Use `clientV2()` for API v2 and `clientV3()`
for triggering, fetching, and listing API v3 runs. The
[`CircleCIAPIClientV1`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV1.kt)
and [`CircleCIAPIClientV1_1`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV1_1.kt)
interfaces describe the legacy endpoints behind the deprecated accessors.

## How a request flows

1. [`CircleCIAPIClientV2.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV2.kt)
   defines the public `CircleCIAPIClientV2` interface and the internal
   `CircleCIAPIClientV2Service` that Retrofit implements. On Cloud, `clientV2()`
   returns the Retrofit service for async calls and wraps it in
   `SynchronousV2Client` for synchronous calls. The Server client delegates
   to `clientV2()` configured for the instance.
   Retrofit annotations define the routes on either interface. For example,
   the public `getMe()` declaration maps to `GET /api/v2/me` and returns an
   RxJava 3 `Observable<User>`.
2. Subscribing runs the HTTP call. `CircleCIAPIClient(token)` uses a
   synchronous call adapter that blocks the subscribing thread. The async
   factories use
   [`AsyncRxJavaCallAdapterFactory`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/AsyncRxJavaCallAdapterFactory.kt)
   to schedule request creation and enqueueing on RxJava's I/O scheduler.
   `ResultNotifications` reserves delivery capacity before subscribing and
   dispatches non-overload results on a bounded pool. API calls, artifact downloads,
   and polling waits use separate pools.
   Preparation rejections use five shared workers with no queue. When all are
   busy, the subscribing thread delivers the error outside the preparation lock.
   HTTP admission rejections originate on preparation workers, so each client
   uses a separate pool of five workers to deliver them. Once an error queues,
   the client rejects new subscriptions before preparation. Only the five active
   preparations and up to `maxPendingCalls` waiting preparations can contribute
   further errors to that queue.
   [`AsyncCallQueue`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/AsyncCallQueue.kt)
   holds pending API calls until the OkHttp dispatcher has capacity for the
   request's host and across all hosts.
   OkHttp sends the token in `Circle-Token` for v2,
   uses Bearer authentication for v3, and uses Basic authentication for the
   legacy clients.
3. For v2, Retrofit uses Gson to serialize request body models in
   [`v2/request`](https://github.com/circleci-tools/CircleCI/tree/master/src/main/kotlin/com/github/unhappychoice/circleci/v2/request)
   to JSON and decode JSON responses into models in
   [`v2/response`](https://github.com/circleci-tools/CircleCI/tree/master/src/main/kotlin/com/github/unhappychoice/circleci/v2/response).
   The v2 Gson configuration in `CircleCIAPIClient.kt` includes custom
   deserializers for pipeline values and `OffsetDateTime`.
   For v3, Retrofit uses the default Gson converter with models in
   [`v3/request`](https://github.com/circleci-tools/CircleCI/tree/master/src/main/kotlin/com/github/unhappychoice/circleci/v3/request)
   and [`v3/response`](https://github.com/circleci-tools/CircleCI/tree/master/src/main/kotlin/com/github/unhappychoice/circleci/v3/response).
   For both synchronous and asynchronous calls, Retrofit defers JSON encoding
   until OkHttp starts the call. Encoding runs on a bounded pool so cancellation
   or the call deadline can stop the wait even if an encoder stalls. The shared
   `encodeRequestBody` interceptor in `CircleCIAPIClient.kt` buffers the encoded
   bytes before sending the request, so the body has a known length and can be
   replayed on eligible redirects. The interceptor passes one-shot bodies,
   duplex bodies, and legacy form bodies such as those used by `addHerokuKey`
   through unchanged.

## How polling works

[`WorkflowPolling.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/WorkflowPolling.kt)
defines `waitForWorkflow` and checks the status returned by `getWorkflowById`.
[`RunPolling.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/RunPolling.kt)
defines `waitForRun` and checks the phase returned by `getRun`. Both pass
their lookup and terminal condition to `pollUntilTerminal` in
[`Polling.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/Polling.kt), which
manages the interval between lookups, the overall deadline, and cancellation.

[`SynchronousPolling.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/SynchronousPolling.kt)
uses separate worker pools for subscribing to lookups and running blocking
HTTP calls. `SynchronousV2Client` and `SynchronousV3Client` route lookups
through `synchronousPoll` only during a wait. A standalone `getWorkflowById`
or `getRun` call on a synchronous client still blocks the subscribing thread.
For async V3 calls, `AsyncV3Client` passes the poll's stop condition to the
subscription so the client can stop work when the wait ends.

See [`WorkflowPollingSpec.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/test/kotlin/com/github/unhappychoice/circleci/WorkflowPollingSpec.kt)
and [`RunPollingSpec.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/test/kotlin/com/github/unhappychoice/circleci/RunPollingSpec.kt)
for the terminal conditions and [`SynchronousPollingSpec.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/test/kotlin/com/github/unhappychoice/circleci/SynchronousPollingSpec.kt)
for how a stopped poll skips the HTTP request.

## Where to make changes

For a v2 endpoint change, start with the public method and follow any
convenience overload to the annotated declaration. For example,
`getOrganizationGroups(orgId, pageToken)` delegates to the overload with
`limit = null`, and `CircleCIAPIClientV2Service` supplies that overload's
`GET /api/v2/organizations/{org-id}/groups` mapping. Follow the annotated
method's parameter and return types to the corresponding models. Use
[`CircleCIAPIClientV2HttpSpec.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/test/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV2HttpSpec.kt)
as an example of testing URL and query encoding, JSON bodies, and response
decoding against a local HTTP server.

For v3 run endpoints, start with
[`CircleCIAPIClientV3.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV3.kt)
and [`CircleCIAPIClientV3HttpSpec.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/test/kotlin/com/github/unhappychoice/circleci/CircleCIAPIClientV3HttpSpec.kt).

For shared HTTP behavior, start with `authenticatedClient` in
`CircleCIAPIClient.kt` and
[`SameOriginRedirectInterceptor.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/SameOriginRedirectInterceptor.kt).
The redirect interceptor only follows eligible redirects that stay on HTTPS
with the same host and port.
[`AuthenticatedTransportSpec.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/test/kotlin/com/github/unhappychoice/circleci/AuthenticatedTransportSpec.kt)
covers authentication and redirect behavior.

When a model field holds a credential or other sensitive value (an API key, a signing secret,
a `parameters`/`values` map that may carry one, etc.), annotate it with `@Redacted` from
[`Redaction.kt`](https://github.com/circleci-tools/CircleCI/blob/master/src/main/kotlin/com/github/unhappychoice/circleci/Redaction.kt) and implement
`toString()` as `redactedToString(this)` instead of hand-writing a field list. `CredentialRedactionSpec.kt`
covers this behavior across the affected models.

See [Contributing](https://github.com/circleci-tools/CircleCI/blob/master/CONTRIBUTING.md#run-the-checks) for the Gradle checks.
