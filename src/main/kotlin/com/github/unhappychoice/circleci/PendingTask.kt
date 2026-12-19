package com.github.unhappychoice.circleci

import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.atomic.AtomicReference

internal class PendingTask(
    private val executor: ThreadPoolExecutor,
    private val action: () -> Unit,
) : Runnable {
    private enum class State { SUBMITTING, QUEUED, STARTED, CANCELLED }

    private val state = AtomicReference(State.SUBMITTING)

    fun submit() {
        if (state.get() == State.CANCELLED) return
        executor.execute(this)
        // Cancellation during execute cannot remove the task until submission succeeds.
        if (state.compareAndExchange(State.SUBMITTING, State.QUEUED) == State.CANCELLED) executor.remove(this)
    }

    override fun run() {
        if (state.getAndSet(State.STARTED) != State.CANCELLED) action()
    }

    fun cancel() {
        val previous = state.getAndUpdate { if (it == State.STARTED) it else State.CANCELLED }
        if (previous == State.QUEUED) executor.remove(this)
    }
}
