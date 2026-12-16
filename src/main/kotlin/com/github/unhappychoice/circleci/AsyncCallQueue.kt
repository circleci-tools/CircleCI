package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicBoolean

internal class AsyncCallQueue(private val maxPendingCalls: Int, dispatcher: Dispatcher? = null) {
    // Serialize admission and enqueue for Retrofit calls sharing this transport.
    private val enqueueLock = Any()
    // Compare only the heads of eligible host queues to preserve arrival order.
    private val pendingByHost = linkedMapOf<String, LinkedHashMap<() -> Unit, Long>>()
    private val needsCapacityPolling = dispatcher != null
    private var pendingCount = 0
    private var nextSequence = 0L
    private var retryScheduled = false

    val dispatcher = dispatcher ?: Dispatcher(
        CompletionExecutor(Dispatcher().executorService, ::onCapacityAvailable)
    )

    fun callFactory(delegate: Call.Factory): Call.Factory = Call.Factory { request ->
        val pollingStopped = pollStopCondition.get()?.takeIf { it.matches(request) }
        newQueuedCall(delegate, request, pollingStopped)
    }

    private fun newQueuedCall(delegate: Call.Factory, request: Request, pollingStopped: PollStopCondition?): Call {
        val pendingLookup = SerialDisposable()
        val taggedRequest = request.newBuilder().tag(SerialDisposable::class.java, pendingLookup).build()
        return QueuedCall(delegate.newCall(taggedRequest), delegate, pendingLookup, pollingStopped)
    }

    private fun enqueuePending(host: String, start: () -> Unit) {
        val wasEmpty = pendingByHost.isEmpty()
        pendingByHost.getOrPut(host) { linkedMapOf() }[start] = nextSequence++
        pendingCount++
        if (wasEmpty || !needsCapacityPolling || pendingCount > maxPendingCalls) admitPending()
    }

    private fun onCapacityAvailable() = synchronized(enqueueLock) { admitPending() }

    private fun removePending(host: String, start: () -> Unit) {
        val calls = pendingByHost.getValue(host)
        calls.remove(start)
        pendingCount--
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
        if (needsCapacityPolling && pendingByHost.isNotEmpty() && !retryScheduled) {
            // Check for capacity changes outside the async executor, such as a raised limit.
            retryScheduled = true
            Schedulers.io().scheduleDirect({
                synchronized(enqueueLock) {
                    retryScheduled = false
                    admitPending()
                }
            }, 25, MILLISECONDS)
        }
    }

    private inner class QueuedCall(
        private val call: Call,
        private val delegate: Call.Factory,
        private val pendingLookup: SerialDisposable,
        private val pollingStopped: PollStopCondition?
    ) : Call by call {
        private val executed = AtomicBoolean()
        private val requestHost = call.request().url.host
        @Volatile
        private var canceled = false
        private var pendingStart: (() -> Unit)? = null

        override fun isExecuted(): Boolean = executed.get()

        // Retrofit uses this state to suppress failures. Transport timeouts must still reach the subscriber.
        override fun isCanceled(): Boolean = canceled

        override fun execute(): Response {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            return call.execute()
        }

        override fun enqueue(responseCallback: Callback) {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            admit(responseCallback, pollingStopped)
        }

        private fun admit(responseCallback: Callback, condition: PollStopCondition?) {
            synchronized(enqueueLock) {
                if (skipOrDefer(responseCallback, condition)) return
                val start: () -> Unit = {
                    pendingStart = null
                    if (!skipOrDefer(responseCallback, condition)) call.enqueue(responseCallback)
                }
                pendingStart = start
                // Consider the new call alongside older eligible calls before charging it a pending slot.
                enqueuePending(requestHost, start)
                if (pendingCount <= maxPendingCalls) return
                removePending(requestHost, start)
                pendingStart = null
            }
            responseCallback.onFailure(this, AsyncCallOverloadException(maxPendingCalls))
        }

        override fun cancel() {
            synchronized(enqueueLock) {
                cancelTransport()
                pendingStart?.let { start ->
                    removePending(requestHost, start)
                    start()
                }
            }
        }

        override fun clone(): Call = newQueuedCall(delegate, call.request(), pollingStopped)

        private fun skipOrDefer(callback: Callback, condition: PollStopCondition?): Boolean {
            if (!canceled && condition?.isStopped?.invoke() != true) return false
            val cancelOnExpiry = condition?.cancelOnExpiry
            if (!canceled && cancelOnExpiry != null) {
                // A decorator's dispose may call back into the queue. Run it outside
                // the admission lock and recheck capacity for an independent lookup.
                cancelOnExpiry(Schedulers.io()).subscribe { expired ->
                    if (expired) cancel()
                    admit(callback, null)
                }
            } else {
                if (!canceled) cancelTransport()
                notifyCanceled(callback)
            }
            return true
        }

        private fun cancelTransport() {
            canceled = true
            try {
                call.cancel()
            } finally {
                pendingLookup.dispose()
            }
        }

        private fun notifyCanceled(callback: Callback) {
            Schedulers.io().scheduleDirect { callback.onFailure(this, IOException("Canceled")) }
        }
    }
}

private class CompletionExecutor(
    private val delegate: ExecutorService,
    private val onComplete: () -> Unit
) : ExecutorService by delegate {
    override fun execute(command: Runnable) = delegate.execute {
        try {
            command.run()
        } finally {
            // OkHttp releases the dispatcher slot before its executor task returns.
            onComplete()
        }
    }
}
