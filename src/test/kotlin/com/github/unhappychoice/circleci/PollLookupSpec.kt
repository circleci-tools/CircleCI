package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object PollLookupSpec : Spek({
    test("a lookup skips subscription when disposal wins the race to register running work") {
        val cancellation = PollCancellation { false }
        cancellation.running.dispose()
        var subscribed = false

        cancellation.runLookup { subscribed = true }

        assertFalse(subscribed)
    }

    test("disposing a running lookup interrupts a blocking decorator") {
        val entered = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = object : CircleCIAPIClientV3 by CircleCIAPIClient("test-token").clientV3() {
            override fun getRun(id: String) = Observable.defer<RunResponse> {
                entered.countDown()
                try {
                    release.await(10, SECONDS)
                } catch (_: InterruptedException) {
                    interrupted.countDown()
                }
                Observable.never()
            }
        }
        val poll = client.waitForRun("blocked", 1.minutes, 1.minutes).test()
        try {
            assertTrue(entered.await(5, SECONDS))
            poll.dispose()
            assertTrue(interrupted.await(5, SECONDS))
            poll.assertEmpty()
        } finally {
            release.countDown()
            poll.dispose()
        }
    }

    test("workflow construction and run subscription share bounded workers before HTTP admission") {
        val entered = CountDownLatch(SYNCHRONOUS_POLL_LIMIT)
        val release = CountDownLatch(1)
        val lookups = ConcurrentLinkedQueue<String>()
        fun gate(id: String) {
            lookups.add(id)
            entered.countDown()
            check(release.await(15, SECONDS))
        }

        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val id = request.target.substringAfterLast('/')
                    return if (request.target.startsWith("/api/v2/")) MockResponse(body = """{"id":"$id","status":"success"}""")
                    else MockResponse(body = """{"data":{"id":"$id","attributes":{"phase":"ended"}}}""")
                }
            }
            server.start()
            val api = CircleCIAPIClient("test-token", server.url("/api/").toString())
            val v2 = api.clientV2()
            val v3 = api.clientV3()
            val workflows = object : CircleCIAPIClientV2 by v2 {
                override fun getWorkflowById(workflowId: String): Observable<Workflow> {
                    gate(workflowId)
                    return v2.getWorkflowById(workflowId)
                }
            }
            val runs = object : CircleCIAPIClientV3 by v3 {
                override fun getRun(id: String) = Observable.defer {
                    gate(id)
                    v3.getRun(id)
                }
            }
            val subscriptions = CompositeDisposable()
            fun run(id: String) = runs.waitForRun(id, 1.minutes, 1.minutes).test().also(subscriptions::add)
            fun workflow(id: String) = workflows.waitForWorkflow(id, 1.minutes, 1.minutes).test().also(subscriptions::add)
            val ids = List(SYNCHRONOUS_POLL_LIMIT) { "held-$it" }
            try {
                val held = ids.mapIndexed { index, id -> if (index % 2 == 0) run(id) else workflow(id) }
                assertTrue(entered.await(5, SECONDS))
                val pending = List(PENDING_POLL_LIMIT - 2) { run("pending-$it") }
                val disposed = run("disposed")
                val expired = workflows.waitForWorkflow("expired", 1.minutes, 1.seconds).test().also(subscriptions::add)
                run("excess").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)
                workflow("excess").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)
                assertEquals(ids.sorted(), lookups.sorted())
                assertEquals(0, server.requestCount)

                disposed.dispose()
                val next = workflow("next")
                expired.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
                val replacement = run("replacement")
                run("full-again").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)
                pending.forEach { it.assertEmpty().dispose() }
                release.countDown()
                held.forEach { it.awaitDone(5, SECONDS).assertComplete() }
                next.awaitDone(5, SECONDS).assertComplete()
                replacement.awaitDone(5, SECONDS).assertComplete()
                assertEquals((ids + "next" + "replacement").sorted(), lookups.sorted())
                assertEquals(ids.size + 2, server.requestCount)
            } finally {
                subscriptions.dispose()
                release.countDown()
            }
        }
    }
})
