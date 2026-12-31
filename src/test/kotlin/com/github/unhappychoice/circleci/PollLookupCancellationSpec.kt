package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object PollLookupCancellationSpec : Spek({
    test("disposal after lookup completion skips scheduling an interrupt") {
        val task = FutureTask { Unit }
        var interruptScheduled = false
        val cancellation = task.onDisposeIfRunning { interruptScheduled = true }

        task.run()
        cancellation.dispose()

        assertFalse(interruptScheduled)
    }

    listOf("disposed", "expired").forEach { state ->
        test("$state lookups release all workers while upstream disposals are blocked") {
            val gate = DisposalGate()
            val entered = CountDownLatch(SYNCHRONOUS_POLL_LIMIT)
            val interrupted = CountDownLatch(SYNCHRONOUS_POLL_LIMIT)
            val release = CountDownLatch(1)
            val runs = object : CircleCIAPIClientV3 by CircleCIAPIClient("test-token").clientV3() {
                override fun getRun(id: String): Observable<RunResponse> = Observable.defer {
                    if (id != "blocked") return@defer gate.source(id.toInt())
                    entered.countDown()
                    try {
                        release.await(15, SECONDS)
                    } catch (_: InterruptedException) {
                        interrupted.countDown()
                    }
                    Observable.never()
                }
            }
            val workflows = object : MockCircleCIAPIClientV2() {
                override fun getWorkflowById(workflowId: String) =
                    super.getWorkflowById(workflowId).map { it.copy(status = "success") }
            }
            val subscriptions = CompositeDisposable()
            try {
                repeat(DISPOSAL_WORKERS) {
                    val wait = runs.waitForRun(it.toString(), 1.minutes, 1.minutes).test().also(subscriptions::add)
                    gate.awaitSubscription()
                    wait.dispose()
                }
                gate.assertSaturated()

                val timeout = if (state == "expired") 1.seconds else 1.minutes
                val waits = List(SYNCHRONOUS_POLL_LIMIT) {
                    runs.waitForRun("blocked", 1.minutes, timeout).test().also(subscriptions::add)
                }
                assertTrue(entered.await(5, SECONDS))
                if (state == "disposed") waits.forEach { it.dispose() }
                assertTrue(interrupted.await(5, SECONDS))
                waits.forEach {
                    if (state == "expired") it.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
                    else it.assertEmpty()
                }
                workflows.waitForWorkflow("id", 1.minutes, 1.minutes).test()
                    .awaitDone(5, SECONDS).assertComplete().assertValue { it.status == "success" }
            } finally {
                release.countDown()
                gate.open()
                subscriptions.dispose()
            }
        }
    }
})
