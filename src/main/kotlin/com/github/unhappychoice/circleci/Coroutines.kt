package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ScheduledThreadPoolExecutor
import kotlinx.coroutines.rx3.await as awaitCompletion
import kotlinx.coroutines.rx3.awaitSingle

/**
 * Suspends until this [Observable] emits its single item, matching the semantics of
 * [Observable.blockingSingle] used by synchronous callers: every client method in this
 * library emits exactly one item on success. Direct asynchronous client calls schedule request creation and enqueue
 * on the RxJava I/O scheduler. Other subscriptions share a pool of eight workers.
 * Cancelling the calling coroutine disposes the subscription, stopping the in-flight HTTP call.
 */
suspend fun <T : Any> Observable<T>.await(): T =
    (if (this is AsyncCallSource) this else subscribeOn(awaitScheduler)).awaitSingle()

/**
 * Suspends until this [Completable] completes, matching the semantics of
 * [Completable.blockingAwait] used by synchronous callers. Direct asynchronous client calls schedule request creation and enqueue
 * on the RxJava I/O scheduler. Other subscriptions share a pool of eight workers.
 * Cancelling the calling coroutine disposes the subscription, stopping the in-flight HTTP call.
 */
suspend fun Completable.await() =
    (if (this is AsyncCallSource) this else subscribeOn(awaitScheduler)).awaitCompletion()

internal val awaitExecutor = ScheduledThreadPoolExecutor(8) { task ->
    Thread(task, "CircleCI-await").apply { isDaemon = true }
}.apply { removeOnCancelPolicy = true }

private val awaitScheduler = Schedulers.from(awaitExecutor)
