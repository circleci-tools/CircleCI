package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import retrofit2.Call
import retrofit2.CallAdapter
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import java.lang.reflect.Type

internal class AsyncRxJavaCallAdapterFactory : CallAdapter.Factory() {
  private val delegate = RxJava3CallAdapterFactory.create()

  override fun get(returnType: Type, annotations: Array<Annotation>, retrofit: Retrofit): CallAdapter<*, *>? =
    delegate.get(returnType, annotations, retrofit)?.let(::scheduleNotifications)

  private fun <T> scheduleNotifications(adapter: CallAdapter<T, *>): CallAdapter<T, Any> =
    object : CallAdapter<T, Any> {
      override fun responseType(): Type = adapter.responseType()

      override fun adapt(call: Call<T>): Any {
        val scheduler = Schedulers.io()
        return when (val source = adapter.adapt(call)) {
          is Observable<*> -> source.observeOn(scheduler, true)
          is Completable -> source.observeOn(scheduler)
          else -> error("Unsupported async RxJava return type")
        }
      }
    }
}
