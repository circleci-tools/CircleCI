# Troubleshooting

## How much of an HTTP error body is available?

On master, all API versions retain up to the first 64 KiB (65,536 bytes) of
the error body in `HttpException.response()?.errorBody()` after any transparent
gzip decompression. This limit can cut off a character or leave JSON incomplete.
The original `Content-Length` header may exceed the retained body size.

If reading the error body throws an `IOException` (for example, because the
connection closes early), the client returns an empty error body and preserves
the HTTP status and response headers. For example, if `error.code()` returns
429, you can still check `error.response()?.headers()?.get("Retry-After")`
even when there is no JSON message to parse.

## Why does `getMe()` return HTTP 401?

Check that you passed a valid personal API token to the client. If you
followed the quick start, check that `CIRCLECI_TOKEN` is set in the process
running your application. For CircleCI Server on master, pass a token
issued by the same instance you pass to `server()` or `serverAsync()`.

## Why do I get "CircleCI API token contains invalid header characters"?

On master, the Cloud client validates the token when you obtain a versioned
client, for example with `clientV2()` or `clientV3()`. For CircleCI Server,
validation happens in `server()` or `serverAsync()`. An invalid header value
raises `IllegalArgumentException` before an API request is sent.

If you read the token from a file or copied it from a command's output, remove
any surrounding line breaks. If the copied value contains other control
characters or non-ASCII characters, copy the original token again.

## Why does the Server client reject my instance URL?

Pass the HTTPS origin, such as `https://ci.example.com:8443`. The client
adds the API path itself. Remove any path such as `/api/v2/`, query string,
fragment, or embedded credentials. An optional trailing slash is accepted.
If the instance redirects to a different HTTPS origin, use its canonical
HTTPS origin directly.

## Why do the Observable imports differ between the release and master?

Version `2.1.2` uses RxJava 2 (`io.reactivex.Observable`). Builds from
master use RxJava 3 (`io.reactivex.rxjava3.core.Observable`). Match the import
and any reactive integrations to the library version your application uses.

## Why does `await()` throw `RejectedExecutionException`?

If the message ends with [`notification queue is full`](#why-do-i-get-notification-queue-is-full),
the client ran out of space to deliver results. Even direct asynchronous
calls that bypass the `await()` worker pool can hit this limit.

On master, the library's `Observable.await()` and `Completable.await()`
extensions share eight workers and a queue of 256 pending subscriptions.
When all workers are busy and the queue is full, the pool rejects new
subscriptions before they start. Raising `maxPendingCalls` only changes
the [asynchronous client's queue limits](#why-do-i-get-asynccalloverloadexception).

Limit how many calls you await concurrently. Cancelling a coroutine while
its subscription is queued frees that slot immediately.

With `async()` or `serverAsync()`, await the API result directly to bypass
the worker pool. For example, if `client` is an asynchronous V2 client,
use `client.getMe().await().login`. Applying an RxJava operator first, as
in `client.getMe().map { it.login }.await()`, uses the shared pool.

## Why do I get "notification queue is full"?

On master, the first word of the error message identifies which operations
share the exhausted pool across clients. `api` covers asynchronous API calls,
`artifact` covers artifact downloads, and `poll` covers both `waitForRun`
and `waitForWorkflow`.

Each pool reserves space for up to 528 subscriptions, including work in
progress, and runs up to 16 callbacks at once. When all slots are taken,
the next subscription receives a `RejectedExecutionException` before its
work starts. Increasing `maxPendingCalls` does not change these limits.

Limit concurrency and dispose of queued subscriptions you no longer
need. Keep callbacks short and avoid blocking on another result from the
same pool. A running callback holds its slot until it returns.

## Why do I get `AsyncCallOverloadException`?

On master, `async()` and `serverAsync()` signal this error before sending
the request. An HTTP 429 response comes from the server and may include a
`Retry-After` header.

Each client has two queues. Subscriptions can wait for a worker to prepare the
request. Prepared calls can then wait for HTTP capacity. If a call cannot
proceed at either stage and that stage's queue is full, the client rejects
it. `maxPendingCalls` limits each queue separately.

Even with room in both queues, the client rejects new subscriptions while
earlier HTTP admission errors are queued for delivery. Keep error handlers
short so those errors can drain. If all five shared workers that report
preparation rejections are busy, your error handler can run on the
subscribing thread before `subscribe()` returns.

Limit how many requests you subscribe to at once. Dispose of queued
subscriptions you no longer need to free their slots. If you need to absorb
short bursts, raise `maxPendingCalls` above the default of 256, for example
with `CircleCIAPIClient.async(token, maxPendingCalls = 512)`. This lets more
calls wait without increasing the number that can run concurrently. Setting
the limit to zero allows only calls that can start immediately.

## Why does an API request time out before a run finishes?

On master, each HTTP call to the Cloud or Server API has a 30-second call
timeout that includes DNS resolution. This applies to synchronous and asynchronous
clients. For a long-running pipeline, use [`waitForRun`](usage.md#v3-clientv3) on
CircleCI Cloud to poll for completion. Its `timeout` controls the overall wait,
while each `getRun` poll still has its own HTTP call timeout. A request error
ends the wait.

The public client factories use the same API call timeout.
`artifactDownloadTimeout` configures the separate
[`downloadArtifact`](usage.md#downloading-artifacts) call only.

## Why does a V2 job result stream fail after emitting items?

On master, [`workflowJobs`, `jobTests`, and `jobArtifacts`](usage.md#streaming-v2-job-results)
emit the current page's items before checking its continuation token. If the
stream signals `IllegalStateException`, the message identifies the cause.

- `Job result pagination exceeded the page budget of …` means the last
  allowed page still had a continuation token. Empty pages count toward
  the default limit of 1,000 pages. If you expect a larger listing, raise
  the limit for that call, for example `client.workflowJobs(workflowId, maxPages = 2_000)`.
- `Repeated continuation token during job result pagination` means the API
  returned a token seen earlier in the same subscription. Raising `maxPages`
  won't help. Use the corresponding single-page method (`getWorkflowJobs`,
  `getTests`, or `getJobArtifacts`) to inspect successive `nextPageToken`
  values and stop if a token repeats.

Retrying starts at the first page. If you save items as they arrive, account
for duplicates when you retry.

## Why does the client reject my artifact download timeout?

On master, the Cloud and Server clients validate `artifactDownloadTimeout`
when you create the client. The value is a `java.time.Duration` that must be
between 1 and 2,147,483,647 milliseconds after truncation to whole milliseconds.
Zero, negative values, positive values shorter than one millisecond, and
values above the limit raise `IllegalArgumentException`.

Omit the argument to use the five-minute default, or pass a value in range
such as `Duration.ofMinutes(20)` for larger artifacts.

## Why does an artifact download fail with "Artifact host resolves to a non-public address"?

On master, `downloadArtifact` can raise this `UnknownHostException` even when
DNS succeeds. By default, the client rejects a host if **any** address in the
DNS response is non-public, even if other addresses are public. It also checks
literal IP addresses. The configured CircleCI Server origin is exempt.

Check the host named in the error. It may be a storage host reached through
a redirect. If you expect a public destination, check the DNS answers from
the environment running your application.

If the host is a trusted private artifact store, pass its exact HTTPS origin
when creating the client, for example
`privateArtifactOrigins = setOf("https://artifacts.internal.example:8443")`.
Omit the artifact path and query string. The client checks each redirect
separately, so allowing the initial origin does not cover a different host
or port. Cross-origin redirects still strip the `Circle-Token` header.
