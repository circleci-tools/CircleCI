package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object PollAdmissionSpec : Spek({
    listOf("disposed", "expired").forEach { reason ->
        test("$reason runs release lookup workers while live admissions remain gated") {
            val runs = GatedRuns()
            val timers = TestScheduler()
            val now = AtomicLong()
            val live = List(runs.capacity) { runs.waitForRun("live-$it", 1.minutes, 1.minutes).test() }
            try {
                assertTrue(runs.entered.await(5, SECONDS))
                assertTrue(runs.submitted.await(5, SECONDS))
                val blocked = List(SYNCHRONOUS_POLL_LIMIT) {
                    runs.waitForRun("blocked-$it", 1.minutes, 1.seconds, null, timers, nanoTime = now::get).test()
                }
                runs.awaitBlockedLookups()
                if (reason == "disposed") {
                    blocked.forEach { it.dispose() }
                } else {
                    // A deadline must release the worker even before the timer delivers its interrupt.
                    now.set(SECONDS.toNanos(1))
                }
                val workflows = object : MockCircleCIAPIClientV2() {
                    override fun getWorkflowById(workflowId: String) =
                        super.getWorkflowById(workflowId).map { it.copy(status = "success") }
                }
                workflows.waitForWorkflow("id", 1.minutes, 1.minutes).test()
                    .awaitDone(5, SECONDS).assertComplete().assertValueCount(1)
                if (reason == "expired") {
                    timers.advanceTimeBy(1, SECONDS)
                    blocked.forEach { it.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java) }
                }
            } finally {
                runs.release.countDown()
                live.forEach { it.awaitDone(5, SECONDS).assertComplete() }
            }
            assertEquals(1L, runs.unexpected.count)
        }
    }
})

private class GatedRuns : CircleCIAPIClientV3 by CircleCIAPIClient("test-token").clientV3() {
    val capacity = 2 * REJECTION_WORKERS + REJECTION_PENDING_LIMIT
    val entered = CountDownLatch(2 * REJECTION_WORKERS)
    val submitted = CountDownLatch(capacity)
    val release = CountDownLatch(1)
    val unexpected = CountDownLatch(1)
    private val workers = ConcurrentLinkedQueue<Thread>()

    override fun getRun(id: String): Observable<RunResponse> = Observable.unsafeCreate { observer ->
        val live = id.startsWith("live-")
        if (!live) workers.add(Thread.currentThread())
        forwardRunPoll(id, Schedulers.io()) {
            if (!live) unexpected.countDown()
            entered.countDown()
            release.await()
            Observable.just(RunResponse(RunResponse.Data(id, RunResponse.Attributes("ended", "success"))))
        }.subscribe(observer)
        if (live) submitted.countDown()
    }

    fun awaitBlockedLookups() {
        val deadline = System.nanoTime() + SECONDS.toNanos(5)
        fun blocked() = workers.count { it.state == Thread.State.WAITING || it.state == Thread.State.TIMED_WAITING }
        while (System.nanoTime() < deadline) {
            if (blocked() == SYNCHRONOUS_POLL_LIMIT) return
            Thread.sleep(1)
        }
        error("Lookup workers did not block on admission")
    }
}
