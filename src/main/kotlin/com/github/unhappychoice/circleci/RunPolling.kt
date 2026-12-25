package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration

/**
 * Polls [CircleCIAPIClientV3.getRun] on subscription until the phase is `ended`.
 * The first poll is scheduled on subscription, with [pollInterval] between subsequent polls.
 * Run and workflow lookup subscriptions share eight workers and 256 pending slots across clients.
 * Synchronous HTTP requests use a separate pool with the same limits.
 * All waits share 528 disposal slots until termination or completion of cancellation.
 * A full queue or exhausted disposal slots emit a [java.util.concurrent.RejectedExecutionException].
 * Under saturation, the subscribing thread may run poll admission and deliver the rejection inline.
 * If all 528 shared poll notification slots are reserved, a new wait emits the same error
 * on the subscribing thread before the first poll.
 * Both durations must be positive and finite. [timeout] includes queueing and requests.
 * A timeout emits a [java.util.concurrent.TimeoutException]. Request errors, including HTTP 429,
 * are forwarded immediately if they arrive before the deadline. Disposing stops polling.
 * Each response must have a non-blank ID matching the requested ID or the wait emits an [IllegalStateException].
 * Missing or null data or attributes, or a missing, null, or blank phase, emit an [IllegalStateException].
 * Later reruns may change the observed outcome.
 * The terminal notification (success, error, or timeout) is delivered off the request scheduler,
 * so a blocking subscriber callback cannot hold a poll worker after its request has completed.
 */
fun CircleCIAPIClientV3.waitForRun(id: String, pollInterval: Duration, timeout: Duration): Single<RunResponse> =
    waitForRun(
        id, pollInterval, timeout,
        requestScheduler = null, timerScheduler = pollTimerScheduler,
        disposalPool = pollDisposals, nanoTime = System::nanoTime
    )

internal fun CircleCIAPIClientV3.waitForRun(
    id: String,
    pollInterval: Duration,
    timeout: Duration,
    requestScheduler: Scheduler?,
    timerScheduler: Scheduler,
    timeoutScheduler: Scheduler = requestScheduler ?: Schedulers.io(),
    notifyScheduler: Scheduler? = requestScheduler,
    disposalPool: DisposalPool? = null,
    nanoTime: () -> Long = { timerScheduler.now(NANOSECONDS) }
): Single<RunResponse> = pollUntilTerminal(
    pollInterval, timeout, requestScheduler, timerScheduler, timeoutScheduler, notifyScheduler, disposalPool, nanoTime,
    timeoutError = { TimeoutException("Run $id did not end within $timeout") },
    request = { pollingStopped -> RunPollContext.wrap(id, pollingStopped, ::getRun) }
) { response ->
    // Gson can leave non-null properties null when fields are absent or explicitly null.
    val data: RunResponse.Data? = response.data
    checkPollingId("Run", id, data?.id)
    val phase = data?.attributes?.phase
    check(!phase.isNullOrBlank()) { "Run $id response must contain a non-blank phase" }
    phase == "ended"
}

internal class AsyncV3Client(private val delegate: CircleCIAPIClientV3) : CircleCIAPIClientV3 by delegate {
    override fun getRun(id: String): Observable<RunResponse> {
        val request = delegate.getRun(id)
        return AsyncObservable(Observable.unsafeCreate { observer ->
            val pollingStopped = RunPollContext.stopConditionFor(id)
            if (pollingStopped == null) request.subscribe(observer)
            else withPollStopCondition(pollingStopped) { request.subscribe(observer) }
        })
    }
}

internal class SynchronousV3Client(private val delegate: CircleCIAPIClientV3) : CircleCIAPIClientV3 by delegate {
    override fun getRun(id: String): Observable<RunResponse> = Observable.defer {
        val pollingStopped = RunPollContext.stopConditionFor(id) ?: return@defer delegate.getRun(id)
        synchronousPoll(pollingStopped) { delegate.getRun(id) }
    }
}
