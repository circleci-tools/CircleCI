package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.CompletableObserver
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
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
          is Observable<*> -> AsyncObservable(Observable.defer {
            val pollingStopped = pollStopCondition.get()
            val request = if (pollingStopped == null) source else Observable.unsafeCreate { observer ->
              withPollStopCondition(pollingStopped) { source.subscribe(observer) }
            }
            // Retrofit emits at most one value. Schedule the result only once it is ready.
            preparation.ready.andThen(request.unsubscribeOn(scheduler))
              .singleElement().let(apiNotifications::deliver).toObservable()
          })
          is Completable -> AsyncCompletable(
            apiNotifications.deliver(preparation.ready.andThen(source.unsubscribeOn(scheduler))),
          )
          else -> error("Unsupported async RxJava return type")
        }
      }
    }
}

// Direct async sources schedule request creation and enqueue on the RxJava I/O scheduler.
internal interface AsyncCallSource

internal class AsyncObservable<T : Any>(private val source: Observable<T>) : Observable<T>(), AsyncCallSource {
  override fun subscribeActual(observer: Observer<in T>) = source.subscribe(observer)
}

private class AsyncCompletable(private val source: Completable) : Completable(), AsyncCallSource {
  override fun subscribeActual(observer: CompletableObserver) = source.subscribe(observer)
}
