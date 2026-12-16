package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration

internal fun <T : Any> pollUntilTerminal(
    pollInterval: Duration,
    timeout: Duration,
    requestScheduler: Scheduler,
    timerScheduler: Scheduler,
    timeoutScheduler: Scheduler,
    notifyScheduler: Scheduler,
    nanoTime: () -> Long,
    timeoutError: () -> Throwable,
    request: (() -> Boolean) -> Observable<T>,
    isTerminal: (T) -> Boolean
): Single<T> {
    require(pollInterval.isPositive() && pollInterval.isFinite()) { "Poll interval must be positive and finite" }
    require(timeout.isPositive() && timeout.isFinite()) { "Timeout must be positive and finite" }

    val timeoutNanos = timeout.inWholeNanoseconds
    return Single.defer {
        val startedAt = nanoTime()
        val stopped = AtomicBoolean()
        val deadlineReached = { nanoTime() - startedAt >= timeoutNanos }
        val pollingStopped = { stopped.get() || deadlineReached() }
        Observable.defer {
            if (pollingStopped()) Observable.never() else request(pollingStopped)
        }
            .subscribeOn(requestScheduler)
            .repeatWhen { completed -> completed.delay(pollInterval.inWholeNanoseconds, NANOSECONDS, timerScheduler) }
            .filter(isTerminal)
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
                Single.error<T>(timeoutError)
                    .subscribeOn(timeoutScheduler)
            )
            .observeOn(notifyScheduler)
    }
}

internal class PollStopCondition(
    val isStopped: () -> Boolean,
    val workflowId: String? = null,
    val cancelOnExpiry: ((Scheduler, queued: Boolean) -> Single<Boolean>)? = null
)

internal val pollStopCondition = ThreadLocal<PollStopCondition>()

internal fun <T> withPollStopCondition(pollingStopped: () -> Boolean, action: () -> T): T =
    withPollStopCondition(PollStopCondition(pollingStopped), action)

internal fun <T> withPollStopCondition(pollingStopped: PollStopCondition, action: () -> T): T {
    val previous = pollStopCondition.get()
    pollStopCondition.set(pollingStopped)
    return try {
        action()
    } finally {
        if (previous == null) pollStopCondition.remove() else pollStopCondition.set(previous)
    }
}

internal val pollTimerScheduler by lazy {
    val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "CircleCI-poll-timer").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    Schedulers.from(executor)
}

internal const val SYNCHRONOUS_POLL_LIMIT = 8

internal val synchronousPollScheduler by lazy {
    val executor = ScheduledThreadPoolExecutor(SYNCHRONOUS_POLL_LIMIT) { task ->
        Thread(task, "CircleCI-request-poll").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    Schedulers.from(executor)
}
