package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableSource
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Captures the current poll for a decorator forwarding a [CircleCIAPIClientV3.getRun] call.
 * Call this before switching schedulers, then apply scheduling operators to the returned source.
 * The [request] is invoked on subscription and may forward an equal copy of [id].
 * Outside a poll, this behaves like [Observable.defer].
 */
fun forwardRunPoll(id: String, request: () -> Observable<RunResponse>): Observable<RunResponse> =
    RunPollContext.forward(id, request)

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
