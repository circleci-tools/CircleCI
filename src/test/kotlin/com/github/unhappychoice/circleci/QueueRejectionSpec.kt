package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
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
    test("disposing queued poll admissions releases every slot before workers resume") {
        assertReleasedSlots { action -> pollAdmissionScheduler.scheduleDirect(action) }
    }

    test("disposing forwarded run polls releases every admission slot while I/O workers are busy") {
        withBlockedWorkers(::submitForwardedPoll) { assertReleasedSlots(::submitForwardedPoll) }
    }

    test("disposing queued rejection notifications releases every slot before workers resume") {
        val rejection = Single.error<Unit>(QueueRejection("Queue full")).notifyResult(Schedulers.trampoline())
        assertReleasedSlots { action -> rejection.subscribe({}, { action() }) }
    }

    test("retrying a cancelled runnable leaves the admission queue empty") {
        BoundedExecutor(::Thread).use { executor ->
            val scheduler = Schedulers.from(executor)
            withBlockedWorkers({ scheduler.scheduleDirect(it) }) {
                val task = executor.submit(Runnable {})
                assertEquals(1, executor.queue.size)
                assertTrue(task.cancel(false))
                assertTrue(executor.queue.isEmpty())

                executor.execute(task as Runnable)
                assertTrue(executor.queue.isEmpty())
            }
        }
    }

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
                awaitQueueWait(worker)
                assertFalse(submitted.isDone)
            }
            assertEquals(interrupted, submitted.get(5, SECONDS))
            assertEquals("CircleCI-poll-admission", callback.get(5, SECONDS))
        }
    }

    test("a live poll resumes on an admission worker when space becomes available") {
        val waiting = CountDownLatch(1)
        val callback = CompletableFuture<String>()
        withFullAdmissionQueue {
            CircleCIWorker({
                Observable.fromCallable { Thread.currentThread().name }
                    .subscribeOnAdmission {
                        waiting.countDown()
                        false
                    }
                    .subscribe(callback::complete, callback::completeExceptionally)
            }, "live-poll").start()
            assertTrue(waiting.await(5, SECONDS))
            assertFalse(callback.isDone)
        }
        assertEquals("CircleCI-poll-admission", callback.get(5, SECONDS))
    }

    test("an executor without a stop condition waits for a free queue slot") {
        val callback = CountDownLatch(1)
        BoundedExecutor(::Thread).use { executor ->
            val scheduler = Schedulers.from(executor)
            withBlockedWorkers({ scheduler.scheduleDirect(it) }) {
                repeat(REJECTION_PENDING_LIMIT) { executor.execute {} }
                val worker = CircleCIWorker({
                    executor.execute { callback.countDown() }
                }, "nested-worker")
                worker.start()
                awaitQueueWait(worker)
                assertEquals(1L, callback.count)
            }
            assertTrue(callback.await(5, SECONDS))
        }
    }

    test("a stopped worker drops a plain runnable when the queue is full") {
        val stopped = ThreadLocal.withInitial<() -> Boolean> { { true } }
        val ran = CountDownLatch(1)
        BoundedExecutor(::Thread, stopped).use { executor ->
            withBlockedWorkers({ Schedulers.from(executor).scheduleDirect(it) }) {
                repeat(REJECTION_PENDING_LIMIT) { executor.execute {} }
                val submitted = CompletableFuture<Unit>()
                CircleCIWorker({
                    executor.execute { ran.countDown() }
                    submitted.complete(Unit)
                }, "stopped-poll").start()
                submitted.get(5, SECONDS)
            }
        }
        assertEquals(1L, ran.count)
    }

    test("a stopped poll skips its request during nested inline admission") {
        withBlockedWorkers(::submitForwardedPoll) {
            withFullAdmissionQueue {
                var checked = false
                val poll = RunPollContext.wrap("run", {
                    checked = true
                    true
                }) { id ->
                    forwardRunPoll(id, Schedulers.io()) { error("Unexpected request") }
                }.subscribeOnAdmission { false }.test()
                try {
                    assertTrue(checked)
                    poll.assertEmpty()
                } finally {
                    poll.dispose()
                }
            }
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

private fun awaitQueueWait(worker: Thread) {
    val deadline = System.nanoTime() + SECONDS.toNanos(5)
    while (worker.state != Thread.State.WAITING && worker.isAlive && System.nanoTime() < deadline) {
        Thread.sleep(1)
    }
    assertEquals(Thread.State.WAITING, worker.state)
}

private fun submitForwardedPoll(action: () -> Unit): Disposable =
    RunPollContext.wrap("run", { false }) { id ->
        forwardRunPoll(id, Schedulers.io()) {
            action()
            Observable.empty()
        }
    }.test()

private fun withFullAdmissionQueue(action: () -> Unit) {
    withBlockedWorkers({ pollAdmissionScheduler.scheduleDirect(it) }) {
        repeat(REJECTION_PENDING_LIMIT) { pollAdmissionScheduler.scheduleDirect {} }
        action()
    }
}

private typealias Submit = (() -> Unit) -> Disposable

private fun assertReleasedSlots(submit: Submit) {
    val cancelled = CountDownLatch(1)
    val replacements = CountDownLatch(REJECTION_PENDING_LIMIT)
    withBlockedWorkers(submit) {
        List(REJECTION_PENDING_LIMIT) { submit { cancelled.countDown() } }.forEach { it.dispose() }
        repeat(REJECTION_PENDING_LIMIT - 2) { submit { replacements.countDown() } }
        assertEquals(REJECTION_PENDING_LIMIT.toLong(), replacements.count)
        assertWorkerAndTimerAdmission(submit, replacements)
    }
    assertTrue(replacements.await(5, SECONDS))
    assertEquals(1L, cancelled.count)
}

private fun assertWorkerAndTimerAdmission(submit: Submit, replacements: CountDownLatch) {
    val submitted = CountDownLatch(2)
    val enqueue = Runnable {
        submit { replacements.countDown() }
        submitted.countDown()
    }
    CircleCIWorker(enqueue, "nested-poll").start()
    pollTimerScheduler.scheduleDirect(enqueue)
    assertTrue(submitted.await(5, SECONDS))
    assertEquals(REJECTION_PENDING_LIMIT.toLong(), replacements.count)
    // Only a full queue runs the next submission inline.
    var caller: Thread? = null
    submit { caller = Thread.currentThread() }
    assertSame(Thread.currentThread(), caller)
}

private fun withBlockedWorkers(submit: Submit, action: () -> Unit) {
    val entered = CountDownLatch(REJECTION_WORKERS)
    val release = CountDownLatch(1)
    try {
        repeat(REJECTION_WORKERS) {
            submit {
                entered.countDown()
                release.await()
            }
        }
        assertTrue(entered.await(5, SECONDS))
        action()
    } finally {
        release.countDown()
    }
}
