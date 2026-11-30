package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.CompletableObserver
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import java.lang.reflect.Type
import retrofit2.Call
import retrofit2.CallAdapter
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory

internal object AsyncCallAdapterFactory : CallAdapter.Factory() {
    private val delegate = RxJava3CallAdapterFactory.create()

    override fun get(returnType: Type, annotations: Array<Annotation>, retrofit: Retrofit): CallAdapter<*, *>? {
        val adapter = delegate.get(returnType, annotations, retrofit) ?: return null
        return wrap(adapter)
    }

    private fun <T> wrap(adapter: CallAdapter<T, *>): CallAdapter<T, Any> = object : CallAdapter<T, Any> {
        override fun responseType(): Type = adapter.responseType()

        override fun adapt(call: Call<T>): Any = when (val source = adapter.adapt(call)) {
            is Observable<*> -> AsyncObservable(source)
            is Completable -> AsyncCompletable(source)
            else -> source
        }
    }
}

// Only Retrofit's direct asynchronous sources are known to enqueue without blocking.
internal interface AsyncCallSource

private class AsyncObservable<T : Any>(private val source: Observable<T>) : Observable<T>(), AsyncCallSource {
    override fun subscribeActual(observer: Observer<in T>) = source.subscribe(observer)
}

private class AsyncCompletable(private val source: Completable) : Completable(), AsyncCallSource {
    override fun subscribeActual(observer: CompletableObserver) = source.subscribe(observer)
}
