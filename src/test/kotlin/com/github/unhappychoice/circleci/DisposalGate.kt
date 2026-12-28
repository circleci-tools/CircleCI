package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit.SECONDS

internal class DisposalGate {
    private val started = Semaphore(0)
    private val entered = CountDownLatch(DISPOSAL_WORKERS)
    private val release = CountDownLatch(1)
    private val completed = CountDownLatch(DISPOSAL_CAPACITY)
    private val disposals = ConcurrentLinkedQueue<Int>()

    fun <T : Any> source(index: Int): Observable<T> = Observable.create { emitter ->
        emitter.setCancellable {
            disposals.add(index)
            entered.countDown()
            if (release.await(20, SECONDS)) completed.countDown()
        }
        started.release()
    }

    fun awaitSubscription() = assertTrue(started.tryAcquire(5, SECONDS))

    fun assertSaturated() {
        assertTrue(entered.await(5, SECONDS))
        assertEquals(DISPOSAL_WORKERS, disposals.size)
        assertEquals(0, started.availablePermits())
    }

    fun open() = release.countDown()

    fun assertAllDisposedOnce() {
        assertTrue(completed.await(5, SECONDS))
        assertEquals((0 until DISPOSAL_CAPACITY).toList(), disposals.sorted())
    }
}
