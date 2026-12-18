package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.FutureTask

internal class AsyncRequestPreparation(private val maxPendingCalls: Int) {
  private val pending = linkedSetOf<FutureTask<Unit>>()
  private var active = 0

  // Keep cancellation attached when andThen switches from the gate to Retrofit.
  fun <T : Any> prepare(source: Observable<T>): Observable<T> = Observable.defer {
    val cancellation = SerialDisposable()
    // Retrofit may report the interrupt before asynchronous call cancellation acquires its lock.
    val request = source.onErrorComplete { cancellation.isDisposed && it is InterruptedException }
      .unsubscribeOn(Schedulers.io())
    ready(cancellation).andThen(request).doOnDispose(cancellation::dispose)
  }

  fun prepare(source: Completable): Completable = prepare(source.toObservable<Any>()).ignoreElements()

  private fun ready(cancellation: SerialDisposable): Completable = Completable.create { emitter ->
    val task = FutureTask { emitter.onComplete() }
    cancellation.set(Disposable.fromFuture(task, true))
    synchronized(pending) {
      if (emitter.isDisposed) return@create
      if (active < MAX_CONCURRENT) {
        active++
      } else if (pending.size < maxPendingCalls) {
        pending.add(task)
        emitter.setCancellable { synchronized(pending) { pending.remove(task) } }
        return@create
      } else {
        emitter.tryOnError(AsyncCallOverloadException(maxPendingCalls))
        return@create
      }
    }
    schedule(task)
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
  }
}
