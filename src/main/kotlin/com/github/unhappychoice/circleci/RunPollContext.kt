package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableSource
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Semaphore

/**
 * Captures the current poll for a decorator forwarding a [CircleCIAPIClientV3.getRun] call.
 * Call this before switching schedulers, then apply scheduling operators to the returned source.
 * Use the overload accepting a [Scheduler] when reusing the returned source across waits.
 * The [request] is invoked on subscription and may forward an equal copy of [id].
 * Outside a poll, this behaves like [Observable.defer].
 */
fun forwardRunPoll(id: String, request: () -> Observable<RunResponse>): Observable<RunResponse> =
    RunPollContext.forward(id, request)

/**
 * Resolves the poll on subscription, then forwards [request] on [scheduler].
 * During a poll, up to four subscriptions can switch to [Schedulers.io] concurrently.
 * Further subscriptions use bounded poll admission until an I/O slot is free.
 * A decorator can retain this cold source across waits for the same [id].
 */
fun forwardRunPoll(id: String, scheduler: Scheduler, request: () -> Observable<RunResponse>): Observable<RunResponse> =
    Observable.defer {
        val stopped = RunPollContext.stopConditionFor(id)
        if (scheduler !== Schedulers.io() || stopped == null) {
            return@defer RunPollContext.forward(id, request).subscribeOn(scheduler)
        }
        val source = RunPollContext.forward(id) {
            if (stopped()) Observable.never() else request()
        }
        if (ioSlots.tryAcquire()) source.subscribeOn(pollIoScheduler) else source.subscribeOnAdmission(stopped)
    }

// Hold the slot until subscribe returns, including any inline rejection callback.
private val ioSlots = Semaphore(REJECTION_WORKERS)
private val pollIoScheduler = Schedulers.from { task ->
    Schedulers.io().scheduleDirect {
        try {
            task.run()
        } finally {
            ioSlots.release()
        }
    }
}

internal object RunPollContext {
    fun wrap(
        id: String,
        pollingStopped: () -> Boolean,
        source: (String) -> Observable<RunResponse>
    ): Observable<RunResponse> = Observable.defer {
        // Forwarding the original instance also works across scheduler switches.
        val pollId = String(id.toCharArray())
        polls[pollId] = pollingStopped
        withPoll(Poll(pollId, pollingStopped, forwarding = false)) {
            val request = source(pollId)
            // A reused cold source can hold an equal ID from a previous wait.
            withPoll(Poll(pollId, pollingStopped, forwarding = true)) { request }
        }.doFinally { polls.remove(pollId) }
    }

    fun stopConditionFor(id: String): (() -> Boolean)? =
        currentPoll.get()?.takeIf { it.forwarding && it.id == id }?.pollingStopped ?: polls[id]

    fun forward(id: String, request: () -> Observable<RunResponse>): Observable<RunResponse> {
        val pollingStopped = currentPoll.get()?.takeIf { it.id == id }?.pollingStopped ?: polls[id]
            ?: return Observable.defer(request)
        return withPoll(Poll(id, pollingStopped, forwarding = true), request)
    }

    private fun withPoll(
        poll: Poll,
        request: () -> Observable<RunResponse>
    ): Observable<RunResponse> = Observable.wrap(ObservableSource<RunResponse> { observer ->
        val previous = currentPoll.get()
        currentPoll.set(poll)
        try {
            Observable.defer(request).subscribe(observer)
        } finally {
            if (previous == null) currentPoll.remove() else currentPoll.set(previous)
        }
    })

    private class Poll(val id: String, val pollingStopped: () -> Boolean, val forwarding: Boolean)

    private val currentPoll = ThreadLocal<Poll>()
    private val polls = Collections.synchronizedMap(IdentityHashMap<String, () -> Boolean>())
}
