package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

object QueueRejectionSpec : Spek({
    test("a rejection already delivered on a rejection worker stays on that worker") {
        val rejection = QueueRejection("Queue full")
        val threads = mutableListOf<Thread>()
        Single.error<Unit>(rejection)
            .notifyResult(Schedulers.trampoline())
            .doOnError { threads.add(Thread.currentThread()) }
            .notifyResult(Schedulers.trampoline())
            .doOnError { threads.add(Thread.currentThread()) }
            .test().awaitDone(5, SECONDS).assertError(rejection)

        assertEquals("CircleCI-queue-rejection", threads[0].name)
        assertSame(threads[0], threads[1])
    }

    listOf(false, true).forEach { interrupted ->
        test("a nested poll waits for admission and preserves interrupted=$interrupted") {
            val submitted = CompletableFuture<Boolean>()
            val callback = CompletableFuture<String>()
            withFullAdmissionQueue {
                val worker = CircleCIWorker({
                    if (interrupted) Thread.currentThread().interrupt()
                    pollAdmissionScheduler.scheduleDirect { callback.complete(Thread.currentThread().name) }
                    submitted.complete(Thread.currentThread().isInterrupted)
                }, "nested-poll")
                worker.start()
                val deadline = System.nanoTime() + SECONDS.toNanos(5)
                while (worker.state != Thread.State.WAITING && worker.isAlive && System.nanoTime() < deadline) {
                    Thread.sleep(1)
                }
                assertEquals(Thread.State.WAITING, worker.state)
                assertFalse(submitted.isDone)
            }
            assertEquals(interrupted, submitted.get(5, SECONDS))
            assertEquals("CircleCI-poll-admission", callback.get(5, SECONDS))
        }
    }

    test("the timer retries worker tasks and skips cancelled admission") {
        val worker = pollAdmissionScheduler.createWorker()
        val resumed = CompletableFuture<String>()
        val tick = CountDownLatch(1)
        try {
            withFullAdmissionQueue {
                pollTimerScheduler.scheduleDirect {
                    pollAdmissionScheduler.scheduleDirect { resumed.complete("cancelled") }.dispose()
                    worker.schedule { resumed.complete(Thread.currentThread().name) }
                    pollTimerScheduler.scheduleDirect({ tick.countDown() }, 30, MILLISECONDS)
                }
                assertTrue(tick.await(5, SECONDS))
                assertFalse(resumed.isDone)
            }
            assertEquals("CircleCI-poll-admission", resumed.get(5, SECONDS))
        } finally {
            worker.dispose()
        }
    }
})

private fun withFullAdmissionQueue(action: () -> Unit) {
    val entered = CountDownLatch(REJECTION_WORKERS)
    val release = CountDownLatch(1)
    try {
        repeat(REJECTION_WORKERS) {
            pollAdmissionScheduler.scheduleDirect {
                entered.countDown()
                release.await()
            }
        }
        assertTrue(entered.await(5, SECONDS))
        repeat(REJECTION_PENDING_LIMIT) { pollAdmissionScheduler.scheduleDirect {} }
        action()
    } finally {
        release.countDown()
    }
}
