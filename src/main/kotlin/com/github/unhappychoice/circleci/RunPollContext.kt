package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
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
        Observable.defer { source(pollId) }.doFinally { deadlines.remove(pollId) }
    }

    fun deadlineFor(id: String): (() -> Boolean)? = deadlines[id]

    private val deadlines = Collections.synchronizedMap(IdentityHashMap<String, () -> Boolean>())
}
