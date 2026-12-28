package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.rx3.await as awaitCompletion
import kotlinx.coroutines.rx3.awaitSingle

/**
 * Suspends until this [Observable] emits its single item, matching the semantics of
 * [Observable.blockingSingle]. Direct asynchronous client calls schedule request creation and
 * enqueue on the RxJava I/O scheduler. Other subscriptions share a pool of eight workers.
 * Both extensions share 256 pending slots. A full queue throws [RejectedExecutionException].
 * An await already running on a worker subscribes inline.
 * Cancelling the calling coroutine removes queued subscriptions and schedules upstream
 * disposal on a separate pool. Each pool reserves up to 528 disposal slots across clients.
 * Exhausting disposal slots throws [RejectedExecutionException] before subscribing upstream.
 */
suspend fun <T : Any> Observable<T>.await(): T =
    when {
        this is AsyncCallSource -> awaitSingle()
        Thread.currentThread() is AwaitThread -> awaitDisposals.bind(this).awaitSingle()
        else -> awaitWorker.andThen(awaitDisposals.bind(this)).awaitSingle()
    }

/**
 * Suspends until this [Completable] completes, matching the semantics of
 * [Completable.blockingAwait], without returning a response value. Direct asynchronous client
 * calls schedule request creation and enqueue on the RxJava I/O scheduler. Other subscriptions
 * share a pool of eight workers.
 * Both extensions share 256 pending slots. A full queue throws [RejectedExecutionException].
 * An await already running on a worker subscribes inline.
 * Cancelling the calling coroutine removes queued subscriptions and schedules upstream
 * disposal on a separate pool. Each pool reserves up to 528 disposal slots across clients.
 * Exhausting disposal slots throws [RejectedExecutionException] before subscribing upstream.
 */
suspend fun Completable.await() =
    when {
        this is AsyncCallSource -> awaitCompletion()
        Thread.currentThread() is AwaitThread -> awaitDisposals.bind(this).awaitCompletion()
        else -> awaitWorker.andThen(awaitDisposals.bind(this)).awaitCompletion()
    }

internal const val AWAIT_PENDING_LIMIT = 256

internal val awaitExecutor = ThreadPoolExecutor(
    8, 8, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(AWAIT_PENDING_LIMIT),
) { task ->
    AwaitThread(task).apply { isDaemon = true }
}

// Completing on a worker starts the andThen subscription on that same thread.
private val awaitWorker = Completable.create { emitter ->
    if (emitter.isDisposed) return@create
    val task = PendingTask(awaitExecutor) { emitter.onComplete() }
    try {
        task.submit()
        emitter.setCancellable(task::cancel)
    } catch (error: RejectedExecutionException) {
        emitter.tryOnError(error)
    }
}

private class AwaitThread(task: Runnable) : Thread(task, "CircleCI-await")
