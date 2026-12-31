package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.Disposable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS

internal const val SYNCHRONOUS_POLL_LIMIT = 8
internal const val PENDING_POLL_LIMIT = 256

internal fun <T : Any> synchronousPoll(stopped: () -> Boolean, request: () -> Observable<T>): Observable<T> =
    pollWorker(requestExecutor, stopped, "Synchronous poll").andThen(Observable.defer {
        if (stopped()) Observable.never() else request()
    })

internal fun lookupWorker(stopped: PollCancellation) =
    pollWorker(lookupExecutor, stopped, "Poll lookup", stopped::runLookup)

private val lookupExecutor = pollExecutor("CircleCI-lookup-poll")
private val requestExecutor = pollExecutor("CircleCI-request-poll")
internal val lookupInterrupts = pollExecutor("CircleCI-lookup-interrupt", SYNCHRONOUS_POLL_LIMIT)

private fun pollExecutor(name: String, capacity: Int = PENDING_POLL_LIMIT) = ThreadPoolExecutor(
    SYNCHRONOUS_POLL_LIMIT, SYNCHRONOUS_POLL_LIMIT, 0L, MILLISECONDS, ArrayBlockingQueue(capacity)
) { task ->
    CircleCIWorker(task, name)
}

// Completing on a worker subscribes to the next stage on that thread.
private fun pollWorker(
    executor: ThreadPoolExecutor,
    stopped: () -> Boolean,
    stage: String,
    runSubscription: (() -> Unit) -> Unit = { it() }
) = Completable.create { emitter ->
    if (emitter.isDisposed || stopped()) return@create
    val task = PendingTask(executor) { runSubscription(emitter::onComplete) }
    try {
        task.submit()
        val pending = (stopped as? PollCancellation)?.pending
        val removal = Disposable.fromRunnable(task::cancel)
        pending?.add(removal)
        emitter.setCancellable {
            pending?.delete(removal)
            removal.dispose()
        }
    } catch (_: RejectedExecutionException) {
        emitter.tryOnError(QueueRejection("$stage queue is full"))
    }
}
