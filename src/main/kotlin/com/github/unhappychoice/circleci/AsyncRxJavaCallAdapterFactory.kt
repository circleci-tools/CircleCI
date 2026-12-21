package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.CompletableObserver
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import retrofit2.Call
import retrofit2.CallAdapter
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import java.lang.reflect.Type

internal class AsyncRxJavaCallAdapterFactory(maxPendingCalls: Int) : CallAdapter.Factory() {
  private val delegate = RxJava3CallAdapterFactory.create()
  private val preparation = AsyncRequestPreparation(maxPendingCalls)

  override fun get(returnType: Type, annotations: Array<Annotation>, retrofit: Retrofit): CallAdapter<*, *>? =
    delegate.get(returnType, annotations, retrofit)?.let(::scheduleCall)

  private fun <T> scheduleCall(adapter: CallAdapter<T, *>): CallAdapter<T, Any> =
    object : CallAdapter<T, Any> {
      override fun responseType(): Type = adapter.responseType()

      override fun adapt(call: Call<T>): Any {
        val scheduler = Schedulers.io()
        // Retrofit cancellation can wait for request body encoding to release the call lock.
        return when (val source = adapter.adapt(call)) {
          // Retrofit emits at most one value. Schedule the result only once it is ready.
          is Observable<*> -> AsyncObservable(
            prepare(source).singleElement().observeOn(scheduler).toObservable(),
          )
          is Completable -> AsyncCompletable(
            prepare(source.toObservable<Unit>()).ignoreElements().observeOn(scheduler),
          )
          else -> error("Unsupported async RxJava return type")
        }
      }
    }

  private fun <T : Any> prepare(source: Observable<T>): Observable<T> = Observable.defer {
    val pollingStopped = pollStopCondition.get()
    val pending = SerialDisposable()
    val request = Observable.unsafeCreate<T> { observer ->
      val previous = pendingAdmission.get()
      pendingAdmission.set(pending)
      try {
        if (pollingStopped == null) source.subscribe(observer)
        else withPollStopCondition(pollingStopped) { source.subscribe(observer) }
      } finally {
        if (previous == null) pendingAdmission.remove() else pendingAdmission.set(previous)
      }
    }
    preparation.ready.andThen(asyncDisposals.bind(request)).doOnDispose(pending::dispose)
  }
}

internal val pendingAdmission = ThreadLocal<SerialDisposable>()

// Direct async sources schedule request creation and enqueue on the RxJava I/O scheduler.
internal interface AsyncCallSource

internal class AsyncObservable<T : Any>(private val source: Observable<T>) : Observable<T>(), AsyncCallSource {
  override fun subscribeActual(observer: Observer<in T>) = source.subscribe(observer)
}

private class AsyncCompletable(private val source: Completable) : Completable(), AsyncCallSource {
  override fun subscribeActual(observer: CompletableObserver) = source.subscribe(observer)
}
