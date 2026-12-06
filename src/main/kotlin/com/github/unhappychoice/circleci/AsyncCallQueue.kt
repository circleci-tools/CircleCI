package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicBoolean

internal class AsyncCallQueue(private val dispatcher: Dispatcher) {
    // Serialize admission and enqueue for Retrofit calls sharing this transport.
    private val enqueueLock = Any()
    // Compare only the heads of eligible host queues to preserve arrival order.
    private val pendingByHost = linkedMapOf<String, LinkedHashMap<() -> Unit, Long>>()
    private var nextSequence = 0L
    private var retryScheduled = false

    fun callFactory(delegate: Call.Factory): Call.Factory = Call.Factory { request ->
        QueuedCall(delegate.newCall(request), pollStopCondition.get())
    }

    private fun enqueuePending(host: String, start: () -> Unit) {
        pendingByHost.getOrPut(host) { linkedMapOf() }[start] = nextSequence++
        if (!retryScheduled) {
            retryScheduled = true
            admitPending()
        }
    }

    private fun removePending(host: String, start: () -> Unit) {
        val calls = pendingByHost[host] ?: return
        calls.remove(start)
        if (calls.isEmpty()) pendingByHost.remove(host)
    }

    private fun admitPending() {
        while (pendingByHost.isNotEmpty()) {
            val running = dispatcher.runningCalls()
            if (running.size >= dispatcher.maxRequests) break
            val runningByHost = running.groupingBy { it.request().url.host }.eachCount()
            val (host, calls) = pendingByHost.entries.asSequence()
                .filter { (host, _) -> (runningByHost[host] ?: 0) < dispatcher.maxRequestsPerHost }
                .minByOrNull { (_, calls) -> calls.entries.first().value } ?: break
            val start = calls.keys.first()
            removePending(host, start)
            start()
        }
        retryScheduled = pendingByHost.isNotEmpty()
        if (retryScheduled) {
            // Dispatcher has no callback for each newly available slot. Share one retry across all waiters.
            Schedulers.computation().scheduleDirect({
                synchronized(enqueueLock) { admitPending() }
            }, 25, MILLISECONDS)
        }
    }

    private inner class QueuedCall(
        private val call: Call,
        private val pollingStopped: (() -> Boolean)?
    ) : Call by call {
        private val executed = AtomicBoolean()
        private val requestHost = call.request().url.host
        private var pendingStart: (() -> Unit)? = null

        override fun isExecuted(): Boolean = executed.get()

        override fun execute(): Response {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            return call.execute()
        }

        override fun enqueue(responseCallback: Callback) {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            synchronized(enqueueLock) {
                if (shouldSkip()) {
                    notifyCanceled(responseCallback)
                    return
                }
                val start: () -> Unit = {
                    pendingStart = null
                    if (shouldSkip()) {
                        notifyCanceled(responseCallback)
                    } else {
                        call.enqueue(responseCallback)
                    }
                }
                pendingStart = start
                enqueuePending(requestHost, start)
            }
        }

        override fun cancel() {
            synchronized(enqueueLock) {
                call.cancel()
                pendingStart?.let { start ->
                    removePending(requestHost, start)
                    start()
                }
            }
        }

        override fun clone(): Call = QueuedCall(call.clone(), pollingStopped)

        private fun shouldSkip(): Boolean {
            if (call.isCanceled()) return true
            if (pollingStopped?.invoke() != true) return false
            // Retrofit ignores failures for canceled calls. The poll owns the timeout notification.
            call.cancel()
            return true
        }

        private fun notifyCanceled(callback: Callback) {
            Schedulers.io().scheduleDirect { callback.onFailure(this, IOException("Canceled")) }
        }
    }
}
