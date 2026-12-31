package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.FutureTask
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.NANOSECONDS
import kotlin.time.Duration

internal fun <T : Any> pollUntilTerminal(
    pollInterval: Duration,
    timeout: Duration,
    requestScheduler: Scheduler?,
    timerScheduler: Scheduler,
    timeoutScheduler: Scheduler,
    notifyScheduler: Scheduler?,
    disposalPool: DisposalPool?,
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
        val deadlineReached = { nanoTime() - startedAt >= timeoutNanos }
        val pollingStopped = PollCancellation(deadlineReached)
        val lookup = Observable.defer {
            if (pollingStopped()) Observable.never() else request(pollingStopped)
        }.switchIfEmpty(Observable.error { IllegalStateException("Status lookup returned no content") })
        val scheduled = requestScheduler?.let { lookup.subscribeOn(it) }
            ?: lookupWorker(pollingStopped).andThen(lookup)
        scheduled.repeatWhen { completed -> completed.delay(pollInterval.inWholeNanoseconds, NANOSECONDS, timerScheduler) }
            .filter(isTerminal)
            .firstOrError()
            .onErrorResumeNext { error ->
                Single.error(if (deadlineReached()) timeoutError() else error)
            }
            .map { response ->
                if (deadlineReached()) throw timeoutError()
                response
            }
            .let { disposalPool?.bind(it) ?: it.unsubscribeOn(timeoutScheduler) }
            .doOnDispose {
                pollingStopped.pending.dispose()
                pollingStopped.running.dispose()
            }
            .timeout(
                timeoutNanos,
                NANOSECONDS,
                timerScheduler,
                Single.error<T>(timeoutError)
                    .subscribeOn(timeoutScheduler)
            )
            .let {
                if (notifyScheduler == null) pollNotifications.deliver(it, polling = true)
                else it.notifyResult(notifyScheduler, polling = true)
            }
    }
}

internal fun checkPollingId(resource: String, expected: String, actual: String?) {
    check(!actual.isNullOrBlank()) { "$resource $expected response must contain a non-blank ID" }
    check(actual == expected) { "$resource $expected response contained a different ID: $actual" }
}

internal class PollCancellation(private val deadlineReached: () -> Boolean) : () -> Boolean {
    // Release queued work immediately even when unsubscribeOn delays HTTP disposal.
    val pending = CompositeDisposable()

    val running = CompositeDisposable()

    override fun invoke() = pending.isDisposed || deadlineReached()

    // Interrupt blocking decorators off the timer, without interrupting a later task on the same worker.
    fun runLookup(subscribe: () -> Unit) {
        val task = FutureTask(subscribe)
        val interrupt = Runnable { task.cancel(true) }
        val cancellation = task.onDisposeIfRunning { lookupInterrupts.execute(interrupt) }
        try {
            if (running.add(cancellation)) task.run()
        } finally {
            // Each lookup worker leaves at most one interrupt queued, even if disposal races completion.
            if (!running.delete(cancellation)) synchronized(task) { lookupInterrupts.remove(interrupt) }
        }
    }
}

internal fun FutureTask<*>.onDisposeIfRunning(action: () -> Unit): Disposable = Disposable.fromRunnable {
    synchronized(this) {
        if (!isDone) action()
    }
}

internal class PollStopCondition(
    val isStopped: () -> Boolean,
    val workflowId: String? = null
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
        PollTimerThread(task)
    }.apply { removeOnCancelPolicy = true }
    Schedulers.from(executor)
}
