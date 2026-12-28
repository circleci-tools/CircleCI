package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.BlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS

internal class AsyncRequestPreparation(
  private val maxPendingCalls: Int,
  private val notifications: ResultNotifications = apiNotifications
) {
  private val pending = linkedSetOf<FutureTask<Unit>>()
  private var active = 0

  // Once an HTTP rejection queues, only previously admitted preparations can add more.
  private val errorCapacity = MAX_CONCURRENT + maxPendingCalls.coerceAtMost(Int.MAX_VALUE - MAX_CONCURRENT)
  private val httpErrors = errorPool(LinkedBlockingQueue(errorCapacity))

  // Keep cancellation attached when andThen switches from the gate to Retrofit.
  fun <T : Any> prepare(source: Observable<T>): Observable<T> = Observable.defer {
    val cancellation = SerialDisposable()
    // Retrofit may report the interrupt before asynchronous call cancellation acquires its lock.
    val request = source.onErrorComplete { it is InterruptedException && cancellation.isDisposed }
    val result = asyncDisposals.bind(request).singleElement()
    notifications.reserve { scheduler ->
      ready(cancellation).andThen(scheduleResult(result, scheduler))
    }.toObservable().doOnDispose(cancellation::dispose)
  }

  fun prepare(source: Completable): Completable = prepare(source.toObservable<Any>()).ignoreElements()

  // Retrofit emits at most one value. Schedule the result only once it is ready.
  private fun <T : Any> scheduleResult(source: Maybe<T>, scheduler: Scheduler): Maybe<T> {
    // A blocking retry cannot wait for the same overload pool that is running its handler.
    val retryFromHandler = currentErrorPool.get() === httpErrors
    return source.materialize().flatMap { result ->
      if (result.error is AsyncCallOverloadException && !retryFromHandler) {
        Single.create { emitter ->
          val task = PendingTask(httpErrors) { emitter.onSuccess(result) }
          emitter.setCancellable(task::cancel)
          task.submit()
        }
      } else {
        Single.just(result).observeOn(scheduler)
      }
    }.dematerialize { it }
  }

  private fun ready(cancellation: SerialDisposable): Completable = Completable.create { emitter ->
    val task = FutureTask { emitter.onComplete() }
    cancellation.set(Disposable.fromFuture(task, true))
    val admitted = synchronized(pending) {
      if (emitter.isDisposed) return@create
      if (httpErrors.queue.isNotEmpty()) return@synchronized false
      if (active < MAX_CONCURRENT) {
        active++
        true
      } else if (pending.size < maxPendingCalls) {
        pending.add(task)
        emitter.setCancellable { synchronized(pending) { pending.remove(task) } }
        return@create
      } else {
        false
      }
    }
    if (admitted) schedule(task) else rejections.execute {
      emitter.tryOnError(AsyncCallOverloadException(maxPendingCalls))
    }
  }

  private fun schedule(task: FutureTask<Unit>) {
    Schedulers.io().scheduleDirect {
      try {
        // Even a task canceled before it starts must return its slot exactly once.
        task.run()
      } finally {
        next()?.let(::schedule)
      }
    }
  }

  private fun next(): FutureTask<Unit>? = synchronized(pending) {
    val next = pending.firstOrNull()
    if (next == null) active-- else pending.remove(next)
    next
  }

  private companion object {
    const val MAX_CONCURRENT = 5
    val currentErrorPool = ThreadLocal<ThreadPoolExecutor>()

    // Only the subscribing thread can run overflow callbacks, always outside the admission lock.
    val rejections = errorPool(SynchronousQueue()).apply {
      rejectedExecutionHandler = ThreadPoolExecutor.CallerRunsPolicy()
    }

    fun errorPool(queue: BlockingQueue<Runnable>) = object : ThreadPoolExecutor(
      MAX_CONCURRENT, MAX_CONCURRENT, 60, SECONDS, queue,
      Thread.ofPlatform().daemon().name("CircleCI-overload-", 0).factory(),
    ) {
      override fun beforeExecute(thread: Thread, task: Runnable) {
        currentErrorPool.set(this)
      }
    }.apply { allowCoreThreadTimeOut(true) }
  }
}
