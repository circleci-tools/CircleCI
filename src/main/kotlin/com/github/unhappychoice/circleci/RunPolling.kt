package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration

/**
 * Polls [CircleCIAPIClientV3.getRun] on subscription until the phase is `ended`.
 * The first poll is scheduled on subscription, with [pollInterval] between subsequent polls.
 * Both durations must be positive and finite. [timeout] includes queueing and requests.
 * A timeout emits a [java.util.concurrent.TimeoutException]. Request errors, including HTTP 429,
 * are forwarded immediately if they arrive before the deadline. Disposing stops polling.
 * A response with a missing, null, or blank phase emits an [IllegalStateException].
 * Later reruns may change the observed outcome.
 * The terminal notification (success, error, or timeout) is delivered off the request scheduler,
 * so a blocking subscriber callback cannot hold a poll worker after its request has completed.
 */
fun CircleCIAPIClientV3.waitForRun(id: String, pollInterval: Duration, timeout: Duration): Single<RunResponse> =
    waitForRun(
        id, pollInterval, timeout,
        Schedulers.io(),
        runTimerScheduler, timeoutScheduler = Schedulers.io(), notifyScheduler = Schedulers.io(),
        nanoTime = System::nanoTime
    )

internal fun CircleCIAPIClientV3.waitForRun(
    id: String,
    pollInterval: Duration,
    timeout: Duration,
    requestScheduler: Scheduler,
    timerScheduler: Scheduler,
    timeoutScheduler: Scheduler = requestScheduler,
    notifyScheduler: Scheduler = requestScheduler,
    nanoTime: () -> Long = { timerScheduler.now(NANOSECONDS) }
): Single<RunResponse> {
    require(pollInterval.isPositive() && pollInterval.isFinite()) { "Poll interval must be positive and finite" }
    require(timeout.isPositive() && timeout.isFinite()) { "Timeout must be positive and finite" }

    val timeoutNanos = timeout.inWholeNanoseconds
    val timeoutError = { TimeoutException("Run $id did not end within $timeout") }
    return Single.defer {
        val startedAt = nanoTime()
        val stopped = AtomicBoolean()
        val deadlineReached = { nanoTime() - startedAt >= timeoutNanos }
        val pollingStopped = { stopped.get() || deadlineReached() }
        Observable.defer {
            if (pollingStopped()) Observable.never() else RunPollContext.wrap(id, pollingStopped, ::getRun)
        }
            .subscribeOn(requestScheduler)
            .repeatWhen { completed -> completed.delay(pollInterval.inWholeNanoseconds, NANOSECONDS, timerScheduler) }
            .filter { response ->
                val phase: String? = response.data.attributes.phase
                check(!phase.isNullOrBlank()) { "Run $id response must contain a non-blank phase" }
                phase == "ended"
            }
            .firstOrError()
            .onErrorResumeNext { error ->
                Single.error(if (deadlineReached()) timeoutError() else error)
            }
            .map { response ->
                if (deadlineReached()) throw timeoutError()
                response
            }
            .unsubscribeOn(timeoutScheduler)
            .doOnDispose { stopped.set(true) }
            .timeout(
                timeoutNanos,
                NANOSECONDS,
                timerScheduler,
                Single.error<RunResponse>(timeoutError)
                    .subscribeOn(timeoutScheduler)
            )
            .observeOn(notifyScheduler)
    }
}

internal val pollStopCondition = ThreadLocal<() -> Boolean>()

internal fun <T> withPollStopCondition(pollingStopped: () -> Boolean, action: () -> T): T {
    val previous = pollStopCondition.get()
    pollStopCondition.set(pollingStopped)
    return try {
        action()
    } finally {
        if (previous == null) pollStopCondition.remove() else pollStopCondition.set(previous)
    }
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
        Observable.defer {
            if (pollingStopped()) Observable.never() else delegate.getRun(id)
        }.subscribeOn(synchronousPollScheduler)
    }
}

internal const val SYNCHRONOUS_POLL_LIMIT = 8

private val runTimerScheduler by lazy {
    val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "CircleCI-run-timer").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    Schedulers.from(executor)
}

private val synchronousPollScheduler by lazy {
    val executor = ScheduledThreadPoolExecutor(SYNCHRONOUS_POLL_LIMIT) { task ->
        Thread(task, "CircleCI-run-poll").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    Schedulers.from(executor)
}
