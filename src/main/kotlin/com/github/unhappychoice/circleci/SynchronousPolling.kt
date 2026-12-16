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
    pollWorker(stopped).andThen(Observable.defer {
        if (stopped()) Observable.never() else request()
    })

private val pollExecutor = ThreadPoolExecutor(
    SYNCHRONOUS_POLL_LIMIT, SYNCHRONOUS_POLL_LIMIT, 0L, MILLISECONDS, ArrayBlockingQueue(PENDING_POLL_LIMIT)
) { task ->
    Thread(task, "CircleCI-request-poll").apply { isDaemon = true }
}

// Completing on a worker subscribes to the synchronous request on that thread.
private fun pollWorker(stopped: () -> Boolean) = Completable.create { emitter ->
    if (emitter.isDisposed || stopped()) return@create
    val task = Runnable { emitter.onComplete() }
    try {
        pollExecutor.execute(task)
        val pending = (stopped as? PollCancellation)?.pending
        val removal = Disposable.fromRunnable { pollExecutor.remove(task) }
        pending?.add(removal)
        emitter.setCancellable {
            pending?.delete(removal)
            removal.dispose()
        }
    } catch (_: RejectedExecutionException) {
        emitter.tryOnError(RejectedExecutionException("Synchronous poll queue is full"))
    }
}
