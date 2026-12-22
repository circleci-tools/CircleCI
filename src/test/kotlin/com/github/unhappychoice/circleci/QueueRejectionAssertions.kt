package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.SECONDS

internal fun assertBoundedRejections(polling: Boolean, forwarded: Boolean = false, rejected: (Int) -> Single<*>) {
    val workers = ConcurrentHashMap.newKeySet<Thread>()
    val ioWorkers = ConcurrentHashMap.newKeySet<Thread>()
    val stages = if (polling) 2 else 1
    val entered = CountDownLatch(REJECTION_WORKERS * stages)
    val backpressure = CountDownLatch(1)
    val release = CountDownLatch(1)
    val lookupCapacity = if (polling) SYNCHRONOUS_POLL_LIMIT + PENDING_POLL_LIMIT else 0
    val capacity = (REJECTION_WORKERS + REJECTION_PENDING_LIMIT) * stages + lookupCapacity
    val resumed = CompletableFuture<String>()
    Executors.newSingleThreadExecutor().use { producer ->
        val burst = producer.submit(Callable {
            val caller = Thread.currentThread()
            List(capacity + 10) { index ->
                rejected(index).doOnError {
                    val thread = Thread.currentThread()
                    if (thread === caller) {
                        backpressure.countDown()
                    } else if (forwarded && thread.name.startsWith("RxCachedThreadScheduler-")) {
                        ioWorkers.add(thread)
                    } else {
                        workers.add(thread)
                        entered.countDown()
                    }
                    release.await()
                }.test()
            }
        })
        try {
            assertTrue(entered.await(5, SECONDS))
            assertTrue(backpressure.await(5, SECONDS))
            assertEquals(REJECTION_WORKERS * stages, workers.size)
            assertTrue(ioWorkers.size <= REJECTION_WORKERS)
            assertTrue(workers.all {
                it.name == "CircleCI-queue-rejection" || (polling && it.name == "CircleCI-poll-admission")
            })
            val tick = CountDownLatch(1)
            pollTimerScheduler.scheduleDirect {
                if (polling) pollAdmissionScheduler.scheduleDirect { resumed.complete(Thread.currentThread().name) }
                tick.countDown()
            }
            assertTrue(tick.await(5, SECONDS))
        } finally {
            release.countDown()
        }
        if (polling) assertEquals("CircleCI-poll-admission", resumed.get(5, SECONDS))
        val observers = burst.get(5, SECONDS)
        assertEquals(capacity + 10, observers.size)
        observers.forEach { it.awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java) }
    }
}

internal fun assertAdmissionWorkerRetries(overflow: Single<*>) {
    val entered = CountDownLatch(REJECTION_WORKERS)
    val release = CountDownLatch(1)
    val drained = CountDownLatch(REJECTION_PENDING_LIMIT)
    val rejection = Single.error<Unit>(QueueRejection("Queue full")).notifyResult(Schedulers.trampoline())
    try {
        repeat(REJECTION_WORKERS) {
            rejection.doOnError {
                entered.countDown()
                release.await()
            }.test()
        }
        assertTrue(entered.await(5, SECONDS))
        repeat(REJECTION_PENDING_LIMIT) { rejection.doOnError { drained.countDown() }.test() }
        assertBlockingRetries(overflow, "CircleCI-poll-admission")
    } finally {
        release.countDown()
    }
    assertTrue(drained.await(5, SECONDS))
}

internal fun assertBlockingRetries(overflow: Single<*>, expectedThread: String = "CircleCI-queue-rejection") {
    val entered = CountDownLatch(REJECTION_WORKERS)
    val retries = List(REJECTION_WORKERS) {
        overflow.doOnError {
            assertEquals(expectedThread, Thread.currentThread().name)
            entered.countDown()
            assertTrue(entered.await(5, SECONDS))
            assertThrows(RejectedExecutionException::class.java) {
                overflow.timeout(5, SECONDS).blockingGet()
            }
        }.test()
    }
    retries.forEach { it.awaitDone(10, SECONDS).assertFailure(RejectedExecutionException::class.java) }
}
