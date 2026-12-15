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

## Why does the client reject my artifact download timeout?

On master, the Cloud and Server clients validate `artifactDownloadTimeout`
when you create the client. The value is a `java.time.Duration` that must be
between 1 and 2,147,483,647 milliseconds after truncation to whole milliseconds.
Zero, negative values, positive values shorter than one millisecond, and
values above the limit raise `IllegalArgumentException`.

Omit the argument to use the five-minute default, or pass a value in range
such as `Duration.ofMinutes(20)` for larger artifacts.
