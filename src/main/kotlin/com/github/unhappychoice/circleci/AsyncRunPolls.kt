package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.observers.DisposableObserver
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import java.util.concurrent.TimeUnit.MILLISECONDS

internal class AsyncRunPolls(private val dispatcher: Dispatcher, private val host: String) {
    // Serialize admission and enqueue with the other Retrofit calls sharing this transport.
    private val enqueueLock = Any()
    private val pending = LinkedHashSet<() -> Unit>()
    private var retryScheduled = false

    fun callFactory(delegate: Call.Factory): Call.Factory = Call.Factory { request ->
        serializeEnqueue(delegate.newCall(request))
    }

    fun wrap(delegate: CircleCIAPIClientV3): CircleCIAPIClientV3 = object : CircleCIAPIClientV3 by delegate {
        override fun getRun(id: String): Observable<RunResponse> {
            val pollingStopped = pollStopCondition.get() ?: return delegate.getRun(id)
            return admit(pollingStopped) { delegate.getRun(id) }
        }
    }

    private fun admit(
        pollingStopped: () -> Boolean,
        request: () -> Observable<RunResponse>
    ): Observable<RunResponse> = Observable.create { emitter ->
        val observer = object : DisposableObserver<RunResponse>() {
            override fun onNext(response: RunResponse) = emitter.onNext(response)
            override fun onComplete() = emitter.onComplete()
            override fun onError(error: Throwable) {
                emitter.tryOnError(error)
            }
        }
        val start: () -> Unit = {
            if (!emitter.isDisposed && !pollingStopped()) {
                Observable.defer(request).subscribe(observer)
            }
        }
        emitter.setDisposable(CompositeDisposable(observer, Disposable.fromRunnable {
            synchronized(enqueueLock) { pending.remove(start) }
        }))
        synchronized(enqueueLock) {
            if (!emitter.isDisposed) {
                pending.add(start)
                if (!retryScheduled) admitPending()
            }
        }
    }

    private fun admitPending() {
        while (pending.isNotEmpty() && hasCapacity()) {
            val iterator = pending.iterator()
            val start = iterator.next()
            iterator.remove()
            start()
        }
        retryScheduled = pending.isNotEmpty()
        if (retryScheduled) {
            // Dispatcher has no callback for each newly available slot. Share one retry across all waiters.
            Schedulers.computation().scheduleDirect({
                synchronized(enqueueLock) { admitPending() }
            }, 25, MILLISECONDS)
        }
    }

    private fun hasCapacity(): Boolean {
        val running = dispatcher.runningCalls()
        return running.size < dispatcher.maxRequests &&
            running.count { it.request().url.host == host } < dispatcher.maxRequestsPerHost
    }

    private fun serializeEnqueue(call: Call): Call = object : Call by call {
        override fun enqueue(responseCallback: Callback) = synchronized(enqueueLock) {
            call.enqueue(responseCallback)
        }

        override fun clone(): Call = serializeEnqueue(call.clone())
    }
}
