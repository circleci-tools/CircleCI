package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableSource
import java.util.Collections
import java.util.IdentityHashMap

internal object RunPollContext {
    fun wrap(
        id: String,
        deadlineReached: () -> Boolean,
        source: (String) -> Observable<RunResponse>
    ): Observable<RunResponse> = Observable.defer {
        // A distinct instance carries the deadline through decorators that forward the ID,
        // even across scheduler switches. Equal IDs from independent calls stay independent.
        val pollId = String(id.toCharArray())
        deadlines[pollId] = deadlineReached
        val poll = Poll(pollId, deadlineReached)
        Observable.wrap(ObservableSource<RunResponse> { observer ->
            val previous = currentPoll.get()
            currentPoll.set(poll)
            try {
                Observable.defer { source(pollId) }.subscribe(observer)
            } finally {
                if (previous == null) currentPoll.remove() else currentPoll.set(previous)
            }
        }).doFinally { deadlines.remove(pollId) }
    }

    // A decorator can recreate the ID while assembling or subscribing on the polling thread.
    fun deadlineFor(id: String): (() -> Boolean)? =
        deadlines[id] ?: currentPoll.get()?.takeIf { it.id == id }?.deadlineReached

    private class Poll(val id: String, val deadlineReached: () -> Boolean)

    private val currentPoll = ThreadLocal<Poll>()
    private val deadlines = Collections.synchronizedMap(IdentityHashMap<String, () -> Boolean>())
}
