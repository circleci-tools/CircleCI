package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.CompletableEmitter
import io.reactivex.rxjava3.schedulers.Schedulers

internal class AsyncRequestPreparation(private val maxPendingCalls: Int) {
  private val pending = linkedSetOf<CompletableEmitter>()
  private var active = 0

  val ready: Completable = Completable.create { emitter ->
    synchronized(pending) {
      if (emitter.isDisposed) return@create
      if (active < MAX_CONCURRENT) {
        active++
      } else if (pending.size < maxPendingCalls) {
        pending.add(emitter)
        emitter.setCancellable { synchronized(pending) { pending.remove(emitter) } }
        return@create
      } else {
        emitter.tryOnError(AsyncCallOverloadException(maxPendingCalls))
        return@create
      }
    }
    schedule(emitter)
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
  }
}
