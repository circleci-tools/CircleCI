package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.functions.Function
import io.reactivex.rxjava3.plugins.RxJavaPlugins

internal class RunPollContext(private val id: String, private val deadlineReached: () -> Boolean) {
    fun wrap(source: () -> Observable<RunResponse>): Observable<RunResponse> =
        Observable.unsafeCreate { observer ->
            run {
                Observable.defer(source).subscribe(object : Observer<RunResponse> {
                    override fun onSubscribe(disposable: Disposable) =
                        withoutContext { observer.onSubscribe(disposable) }

                    override fun onNext(response: RunResponse) = withoutContext { observer.onNext(response) }

                    override fun onError(error: Throwable) = withoutContext { observer.onError(error) }

                    override fun onComplete() = withoutContext { observer.onComplete() }
                })
            }
        }

    private fun run(action: () -> Unit) {
        val handlerAcquired = acquireScheduleHandler()
        val previous = current.get()
        current.set(this)
        try {
            action()
        } finally {
            restore(previous)
            if (handlerAcquired) releaseScheduleHandler()
        }
    }

    companion object {
        fun deadlineFor(id: String): (() -> Boolean)? = current.get()?.takeIf { it.id == id }?.deadlineReached

        fun withoutContext(action: () -> Unit) {
            val previous = current.get()
            current.remove()
            try {
                action()
            } finally {
                restore(previous)
            }
        }

        private val current = ThreadLocal<RunPollContext>()
        private val handlerLock = Any()
        private var activeScopes = 0
        private var scheduleHandler: PollScheduleHandler? = null

        // RxJava decorates scheduled tasks at submission, before the subscribing thread changes.
        private fun acquireScheduleHandler(): Boolean = synchronized(handlerLock) {
            if (RxJavaPlugins.isLockdown()) return@synchronized false
            if (activeScopes == 0) {
                val handler = PollScheduleHandler(RxJavaPlugins.getScheduleHandler())
                RxJavaPlugins.setScheduleHandler(handler)
                scheduleHandler = handler
            }
            activeScopes++
            true
        }

        private fun releaseScheduleHandler() = synchronized(handlerLock) {
            activeScopes--
            if (activeScopes == 0) {
                val handler = checkNotNull(scheduleHandler)
                if (!RxJavaPlugins.isLockdown() && RxJavaPlugins.getScheduleHandler() === handler) {
                    RxJavaPlugins.setScheduleHandler(handler.previous)
                }
                scheduleHandler = null
            }
        }

        private fun restore(previous: RunPollContext?) {
            if (previous == null) current.remove() else current.set(previous)
        }
    }

    private class PollScheduleHandler(val previous: Function<in Runnable, out Runnable>?) :
        Function<Runnable, Runnable> {
        override fun apply(task: Runnable): Runnable {
            val context = current.get()
            val decorated = previous?.apply(task) ?: task
            return if (context == null) decorated else Runnable { context.run(decorated::run) }
        }
    }
}
