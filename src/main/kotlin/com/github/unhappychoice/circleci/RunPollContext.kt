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
fun forwardRunPoll(id: String, request: () -> Observable<RunResponse>): Observable<RunResponse> {
    val pollingStopped = RunPollContext.stopConditionFor(id) ?: return Observable.defer(request)
    return RunPollContext.withPoll(id, pollingStopped, request)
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
        withPoll(pollId, pollingStopped) { source(pollId) }.doFinally { polls.remove(pollId) }
    }

    fun stopConditionFor(id: String): (() -> Boolean)? =
        polls[id] ?: currentPoll.get()?.takeIf { it.id == id }?.pollingStopped

    fun withPoll(
        id: String,
        pollingStopped: () -> Boolean,
        request: () -> Observable<RunResponse>
    ): Observable<RunResponse> = Observable.wrap(ObservableSource<RunResponse> { observer ->
        val previous = currentPoll.get()
        currentPoll.set(Poll(id, pollingStopped))
        try {
            Observable.defer(request).subscribe(observer)
        } finally {
            currentPoll.set(previous)
        }
    })

    private class Poll(val id: String, val pollingStopped: () -> Boolean)

    private val currentPoll = ThreadLocal<Poll>()
    private val polls = Collections.synchronizedMap(IdentityHashMap<String, () -> Boolean>())
}
