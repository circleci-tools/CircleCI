package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ScheduledThreadPoolExecutor
import kotlinx.coroutines.rx3.await as awaitCompletion
import kotlinx.coroutines.rx3.awaitSingle

/**
 * Suspends until this [Observable] emits its single item, matching the semantics of
 * [Observable.blockingSingle]. Direct asynchronous client calls schedule request creation and
 * enqueue on the RxJava I/O scheduler. Other subscriptions share a pool of eight workers.
 * An await already running on a worker subscribes inline.
 * Cancelling the calling coroutine removes queued subscriptions and schedules upstream
 * disposal on the RxJava I/O scheduler to stop in-flight HTTP calls.
 */
suspend fun <T : Any> Observable<T>.await(): T =
    when {
        this is AsyncCallSource -> awaitSingle()
        Thread.currentThread() is AwaitThread -> unsubscribeOn(Schedulers.io()).awaitSingle()
        else -> unsubscribeOn(Schedulers.io()).subscribeOn(awaitScheduler).awaitSingle()
    }

/**
 * Suspends until this [Completable] completes, matching the semantics of
 * [Completable.blockingAwait], without returning a response value. Direct asynchronous client
 * calls schedule request creation and enqueue on the RxJava I/O scheduler. Other subscriptions
 * share a pool of eight workers.
 * An await already running on a worker subscribes inline.
 * Cancelling the calling coroutine removes queued subscriptions and schedules upstream
 * disposal on the RxJava I/O scheduler to stop in-flight HTTP calls.
 */
suspend fun Completable.await() =
    when {
        this is AsyncCallSource -> awaitCompletion()
        Thread.currentThread() is AwaitThread -> unsubscribeOn(Schedulers.io()).awaitCompletion()
        else -> unsubscribeOn(Schedulers.io()).subscribeOn(awaitScheduler).awaitCompletion()
    }

internal val awaitExecutor = ScheduledThreadPoolExecutor(8) { task ->
    AwaitThread(task).apply { isDaemon = true }
}.apply { removeOnCancelPolicy = true }

private val awaitScheduler = Schedulers.from(awaitExecutor)

private class AwaitThread(task: Runnable) : Thread(task, "CircleCI-await")
