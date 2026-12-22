package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.CompletableEmitter
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS

internal class AsyncRequestPreparation(private val maxPendingCalls: Int) {
  private val pending = linkedSetOf<CompletableEmitter>()
  private var active = 0

  // Once an HTTP rejection queues, only previously admitted preparations can add more.
  private val errorCapacity = MAX_CONCURRENT + maxPendingCalls.coerceAtMost(Int.MAX_VALUE - MAX_CONCURRENT)
  private val httpErrors = errorPool(LinkedBlockingQueue(errorCapacity))
  val httpErrorScheduler = Schedulers.from(httpErrors)

  val ready: Completable = Completable.create { emitter ->
    val admitted = synchronized(pending) {
      if (emitter.isDisposed) return@create
      if (httpErrors.queue.isNotEmpty()) return@synchronized false
      if (active < MAX_CONCURRENT) {
        active++
        true
      } else if (pending.size < maxPendingCalls) {
        pending.add(emitter)
        emitter.setCancellable { synchronized(pending) { pending.remove(emitter) } }
        return@create
      } else {
        false
      }
    }
    if (admitted) schedule(emitter) else rejections.execute {
      emitter.tryOnError(AsyncCallOverloadException(maxPendingCalls))
    }
  }

  private fun schedule(emitter: CompletableEmitter) {
    Schedulers.io().scheduleDirect {
      try {
        // andThen subscribes to Retrofit inline, returning once the call has been enqueued.
        emitter.onComplete()
      } finally {
        next()?.let(::schedule)
      }
    }
  }

  private fun next(): CompletableEmitter? = synchronized(pending) {
    val next = pending.firstOrNull()
    if (next == null) active-- else pending.remove(next)
    next
  }

  private companion object {
    const val MAX_CONCURRENT = 5

    // Only the subscribing thread can run overflow callbacks, always outside the admission lock.
    val rejections = errorPool(SynchronousQueue()).apply {
      rejectedExecutionHandler = ThreadPoolExecutor.CallerRunsPolicy()
    }

    fun errorPool(queue: BlockingQueue<Runnable>) = ThreadPoolExecutor(
      MAX_CONCURRENT, MAX_CONCURRENT, 60, SECONDS, queue,
      Thread.ofPlatform().daemon().name("CircleCI-overload-", 0).factory(),
    ).apply { allowCoreThreadTimeOut(true) }
  }
}
