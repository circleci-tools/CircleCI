package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.Disposable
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
    private typealias Cancellations = MutableList<QueuedCall>
    private typealias PendingStart = (Cancellations) -> Unit

    // Serialize admission and enqueue for Retrofit calls sharing this transport.
    private val enqueueLock = Any()
    // Compare only the heads of eligible host queues to preserve arrival order.
    private val pendingByHost = linkedMapOf<String, LinkedHashMap<PendingStart, Long>>()
    private val needsCapacityPolling = dispatcher != null
    private var pendingCount = 0
    private var nextSequence = 0L
    private var retryScheduled = false

    val dispatcher = dispatcher ?: Dispatcher(
        CompletionExecutor(Dispatcher().executorService, ::onCapacityAvailable)
    )

    fun callFactory(delegate: Call.Factory): Call.Factory = Call.Factory { request ->
        val pollingStopped = pollStopCondition.get()?.takeIf { it.matches(request) }?.isStopped
        newQueuedCall(delegate, request, pollingStopped)
    }

    private fun newQueuedCall(delegate: Call.Factory, request: Request, pollingStopped: (() -> Boolean)?): Call {
        val pendingLookup = SerialDisposable()
        val taggedRequest = request.newBuilder().tag(SerialDisposable::class.java, pendingLookup).build()
        return QueuedCall(delegate.newCall(taggedRequest), delegate, pendingLookup, pollingStopped)
    }

    private fun enqueuePending(host: String, start: PendingStart, cancellations: Cancellations) {
        val wasEmpty = pendingByHost.isEmpty()
        pendingByHost.getOrPut(host) { linkedMapOf() }[start] = nextSequence++
        pendingCount++
        if (wasEmpty || !needsCapacityPolling || pendingCount > maxPendingCalls) admitPending(cancellations)
    }

    private fun onCapacityAvailable() = withAdmission(::admitPending)

    private inline fun withAdmission(block: (Cancellations) -> Unit) {
        val cancellations = mutableListOf<QueuedCall>()
        try {
            synchronized(enqueueLock) { block(cancellations) }
        } finally {
            // OkHttp cancellation listeners can block admission for unrelated calls.
            cancellations.forEach { it.cancelTransport() }
        }
    }

    private fun removePending(host: String, start: PendingStart) {
        val calls = pendingByHost.getValue(host)
        calls.remove(start)
        pendingCount--
        if (calls.isEmpty()) pendingByHost.remove(host)
    }

    private fun admitPending(cancellations: Cancellations) {
        while (pendingByHost.isNotEmpty()) {
            val running = dispatcher.runningCalls()
            if (running.size >= dispatcher.maxRequests) break
            val runningByHost = running.groupingBy { it.request().url.host }.eachCount()
            val (host, calls) = pendingByHost.entries.asSequence()
                .filter { (host, _) -> (runningByHost[host] ?: 0) < dispatcher.maxRequestsPerHost }
                .minByOrNull { (_, calls) -> calls.entries.first().value } ?: break
            val start = calls.keys.first()
            removePending(host, start)
            start(cancellations)
        }
        if (needsCapacityPolling && pendingByHost.isNotEmpty() && !retryScheduled) {
            // Check for capacity changes outside the async executor, such as a raised limit.
            retryScheduled = true
            Schedulers.io().scheduleDirect({
                withAdmission { retryCancellations ->
                    retryScheduled = false
                    admitPending(retryCancellations)
                }
            }, 25, MILLISECONDS)
        }
    }

    private inner class QueuedCall(
        private val call: Call,
        private val delegate: Call.Factory,
        private val pendingLookup: SerialDisposable,
        private val pollingStopped: (() -> Boolean)?
    ) : Call by call {
        private val executed = AtomicBoolean()
        private val requestHost = call.request().url.host
        @Volatile
        private var canceled = false
        private var transportCancellationRequested = false
        private var pendingStart: PendingStart? = null

        override fun isExecuted(): Boolean = executed.get()

        // Retrofit uses this state to suppress failures. Transport timeouts must still reach the subscriber.
        override fun isCanceled(): Boolean = canceled

        override fun execute(): Response {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            return call.execute()
        }

        override fun enqueue(responseCallback: Callback) {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            withAdmission { cancellations ->
                if (shouldSkip(cancellations)) {
                    notifyCanceled(responseCallback)
                    return
                }
                val pending = pendingAdmission.get()
                val start: PendingStart = { cancellationsAtStart ->
                    pending?.replace(null)
                    pendingStart = null
                    if (pending?.isDisposed == true) canceled = true
                    if (shouldSkip(cancellationsAtStart)) {
                        notifyCanceled(responseCallback)
                    } else {
                        call.enqueue(responseCallback)
                    }
                }
                pendingStart = start
                // Consider the new call alongside older eligible calls before charging it a pending slot.
                enqueuePending(requestHost, start, cancellations)
                if (pendingCount <= maxPendingCalls) {
                    if (pendingStart != null) pending?.set(Disposable.fromAction {
                        withAdmission(::withdrawPending)
                    })
                    return
                }
                removePending(requestHost, start)
                pendingStart = null
            }
            responseCallback.onFailure(this, AsyncCallOverloadException(maxPendingCalls))
        }

        // Free the queue slot immediately. Retrofit and transport cancellation stay on the disposal pool.
        private fun withdrawPending(cancellations: Cancellations) {
            val start = pendingStart ?: return
            canceled = true
            removePending(requestHost, start)
            start(cancellations)
        }

        override fun cancel() {
            withAdmission { cancellations ->
                if (transportCancellationRequested) return
                markCanceled(cancellations)
                withdrawPending(cancellations)
            }
        }

        override fun clone(): Call = newQueuedCall(delegate, call.request(), pollingStopped)

        private fun shouldSkip(cancellations: Cancellations): Boolean {
            if (canceled) return true
            if (pollingStopped?.invoke() != true) return false
            // The poll owns the deadline notification when admission expires.
            markCanceled(cancellations)
            return true
        }

        private fun markCanceled(cancellations: Cancellations) {
            canceled = true
            transportCancellationRequested = true
            cancellations.add(this)
        }

        fun cancelTransport() {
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
