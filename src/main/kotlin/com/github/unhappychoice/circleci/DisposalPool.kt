package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicBoolean

internal const val DISPOSAL_WORKERS = 8
internal const val DISPOSAL_CAPACITY = 528

internal val pollDisposals = DisposalPool("poll")
internal val awaitDisposals = DisposalPool("await")
internal val asyncDisposals = DisposalPool("async")

internal class DisposalPool(name: String) {
    private val slots = Semaphore(DISPOSAL_CAPACITY)
    // Even if all workers are between releasing a slot and taking their next task,
    // the queue can accept every outstanding reservation.
    private val executor = ThreadPoolExecutor(
        DISPOSAL_WORKERS, DISPOSAL_WORKERS, 0L, MILLISECONDS, ArrayBlockingQueue(DISPOSAL_CAPACITY)
    ) { task ->
        Thread(task, "CircleCI-$name-dispose").apply { isDaemon = true }
    }

    fun <T : Any> bind(source: Single<T>): Single<T> = Single.defer {
        val slot = reserve()
        source.unsubscribeOn(slot.scheduler).doOnTerminate(slot::release)
    }

    fun <T : Any> bind(source: Observable<T>): Observable<T> = Observable.defer {
        val slot = reserve()
        source.unsubscribeOn(slot.scheduler).doOnTerminate(slot::release)
    }

    fun bind(source: Completable): Completable = Completable.defer {
        val slot = reserve()
        source.unsubscribeOn(slot.scheduler).doOnTerminate(slot::release)
    }

    private fun reserve(): Reservation {
        if (!slots.tryAcquire()) throw RejectedExecutionException("No upstream disposal slots available")
        return Reservation()
    }

    private inner class Reservation {
        // Termination and cancellation can race. Only the winner owns the slot.
        private val claimed = AtomicBoolean()
        val scheduler = Schedulers.from { task ->
            if (claimed.compareAndSet(false, true)) {
                executor.execute {
                    try {
                        task.run()
                    } finally {
                        slots.release()
                    }
                }
            }
        }

        fun release() {
            if (claimed.compareAndSet(false, true)) slots.release()
        }
    }
}
