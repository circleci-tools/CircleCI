package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

object AsyncRunPollingSpec : Spek({
    test("nested async poll scopes restore the outer stop condition after an error") {
        val outerStopped = { false }
        val innerStopped = { true }
        val failure = IOException("Poll request failed")

        withPollStopCondition(outerStopped) {
            val error = assertThrows(IOException::class.java) {
                withPollStopCondition(innerStopped) {
                    assertSame(innerStopped, pollStopCondition.get())
                    throw failure
                }
            }
            assertSame(failure, error)
            assertSame(outerStopped, pollStopCondition.get())
        }
        assertNull(pollStopCondition.get())
    }

    listOf("global", "per-host").forEach { limit ->
        test("expired and disposed async polls stay out of the dispatcher at its $limit limit") {
            verifySaturatedDispatcher(globalLimit = limit == "global")
        }
    }

    test("a regular request can take the slot before a queued poll reaches its final deadline check") {
        val elapsed = AtomicLong()
        val timers = TestScheduler()
        val releaseFirst = CountDownLatch(1)
        val subscriptions = CompositeDisposable()
        val transport = OkHttpClient.Builder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 1 })
            .eventListener(object : EventListener() {
                override fun callStart(call: Call) {
                    if (call.request().url.encodedPath == "/api/v2/pipeline/next/workflow") {
                        elapsed.set(1.seconds.inWholeNanoseconds)
                    }
                }
            }).build()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target == "/api/v2/pipeline/held/workflow") releaseFirst.await(10, SECONDS)
                    return MockResponse(body = """{"items":[],"next_page_token":null}""")
                }
            }
            server.start()
            val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)
            val v2 = api.clientV2()
            try {
                v2.getPipelineWorkflows("held").test().also(subscriptions::add)
                assertEquals("/api/v2/pipeline/held/workflow", server.takeRequest(5, SECONDS)?.target)
                val poll = api.clientV3().waitForRun(
                    "expired", 1.minutes, 1.seconds, Schedulers.trampoline(), timers, nanoTime = elapsed::get
                ).test().also(subscriptions::add)
                val next = v2.getPipelineWorkflows("next").test().also(subscriptions::add)
                releaseFirst.countDown()

                assertEquals("/api/v2/pipeline/next/workflow", server.takeRequest(5, SECONDS)?.target)
                next.awaitDone(5, SECONDS).assertComplete().assertValueCount(1)
                poll.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
                assertEquals(0L, timers.now(SECONDS))
                assertEquals(2, server.requestCount)
            } finally {
                releaseFirst.countDown()
                subscriptions.dispose()
            }
        }
    }

    test("async polling schedules the next request after a nonterminal response and forwards HTTP errors") {
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = """{"data":{"id":"run-id","attributes":{"phase":"running"}}}"""))
            server.enqueue(MockResponse(code = 429))
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV3()
            val wait = client.waitForRun("active", 1.seconds, 1.minutes).test()
            try {
                wait.awaitDone(5, SECONDS).assertError { it is HttpException && it.code() == 429 }
                assertEquals(2, server.requestCount)
            } finally {
                wait.dispose()
            }
        }
    }

    test("a poll disposed before subscription never starts") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV3()
            queuedPoll(client, "disposed") { false }.test(true).assertEmpty()
            assertEquals(0, server.requestCount)
        }
    }

    test("cloning a wrapped call creates an independently cancelable HTTP call") {
        MockWebServer().use { server ->
            server.enqueue(endedAsyncRun())
            server.start()
            val transport = OkHttpClient()
            val url = server.url("/api/v3/runs/cloned")
            val calls = AsyncRunPolls(transport.dispatcher, url.host).callFactory(transport)
            val original = calls.newCall(Request.Builder().url(url).build())
            val clone = original.clone()
            original.cancel()

            assertFalse(clone.isExecuted())
            clone.execute().use { assertTrue(it.isSuccessful) }
            assertTrue(clone.isExecuted())
            assertThrows(IllegalStateException::class.java) { clone.execute().close() }

            val failure = CompletableFuture<IOException>()
            val callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    failure.complete(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    failure.completeExceptionally(AssertionError("Canceled call received a response"))
                }
            }
            original.enqueue(callback)
            assertEquals("Canceled", failure.get(5, SECONDS).message)
            assertThrows(IllegalStateException::class.java) { original.enqueue(callback) }
            assertTrue(original.isCanceled())
            assertEquals("/api/v3/runs/cloned", server.takeRequest(5, SECONDS)?.target)
        }
    }

    test("disposing an in-flight async poll cancels its HTTP call") {
        val canceled = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val transport = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) = canceled.countDown()
        }).build()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    releaseResponse.await(10, SECONDS)
                    return endedAsyncRun()
                }
            }
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV3()
            val wait = client.waitForRun("active", 1.minutes, 1.minutes).test()
            try {
                assertEquals("/api/v3/runs/active", server.takeRequest(5, SECONDS)?.target)
                wait.dispose()
                assertTrue(canceled.await(5, SECONDS))
                wait.assertEmpty()
            } finally {
                wait.dispose()
                releaseResponse.countDown()
            }
        }
    }
})

private fun verifySaturatedDispatcher(globalLimit: Boolean) {
    val heldWorkflowPath = "/api/v2/pipeline/held-first/workflow"
    val heldRunPath = "/api/v3/runs/held-other"
    val releaseFirst = CountDownLatch(1)
    val releaseOther = CountDownLatch(1)
    val dispatcher = okhttp3.Dispatcher().apply {
        if (globalLimit) maxRequests = 2 else maxRequestsPerHost = 2
    }
    val transport = OkHttpClient.Builder().dispatcher(dispatcher).build()
    MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                when (request.target) {
                    heldWorkflowPath -> {
                        releaseFirst.await(10, SECONDS)
                        return MockResponse(body = """{"items":[],"next_page_token":null}""")
                    }
                    heldRunPath -> releaseOther.await(10, SECONDS)
                }
                return endedAsyncRun()
            }
        }
        server.start()
        val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)
        val client = api.clientV3()
        val workflow = api.clientV2().getPipelineWorkflows("held-first").test()
        val held = listOf(workflow, client.getRun("held-other").test())
        try {
            assertEquals(setOf(heldWorkflowPath, heldRunPath), held.map {
                server.takeRequest(5, SECONDS)?.target
            }.toSet())

            val timers = TestScheduler()
            val requests = Schedulers.trampoline()
            val expired = List(20) {
                client.waitForRun("expired-$it", 1.minutes, 1.seconds, requests, timers).test()
            }
            val disposed = client.waitForRun("disposed", 1.minutes, 1.minutes, requests, timers).test()
            val elapsed = AtomicLong()
            val elapsedDeadline = client.waitForRun(
                "elapsed", 1.minutes, 2.seconds, requests, timers, nanoTime = elapsed::get
            ).test()
            val admissionStarted = CountDownLatch(1)
            val resumeAdmission = CountDownLatch(1)
            val gate = queuedPoll(client, "gate") {
                admissionStarted.countDown()
                resumeAdmission.await(10, SECONDS)
                true
            }.test()
            val canceledDuringAdmission = queuedPoll(client, "canceled-during-admission") { false }.test()
            val cancel = Thread { canceledDuringAdmission.dispose() }
            val fresh = client.waitForRun("fresh", 1.minutes, 1.minutes, requests, timers).test()
            try {
                disposed.dispose()
                timers.advanceTimeBy(1, SECONDS)
                expired.forEach { it.assertFailure(TimeoutException::class.java) }
                assertEquals(2, dispatcher.runningCallsCount())
                assertTrue(dispatcher.queuedCalls().isEmpty())
                fresh.assertEmpty()

                // Pass the deadline before the timeout scheduler has delivered its notification.
                elapsed.set(2.seconds.inWholeNanoseconds)
                releaseFirst.countDown()
                workflow.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValue { it.items.isEmpty() }
                assertTrue(admissionStarted.await(5, SECONDS))
                cancel.start()
                // Disposal marks the emitter before waiting for the admission lock to remove it.
                val started = TimeSource.Monotonic.markNow()
                while (cancel.state != Thread.State.BLOCKED && started.elapsedNow() < 5.seconds) Thread.yield()
                assertEquals(Thread.State.BLOCKED, cancel.state)
                resumeAdmission.countDown()
                assertEquals("/api/v3/runs/fresh", server.takeRequest(5, SECONDS)?.target)
                fresh.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                disposed.assertEmpty()
                elapsedDeadline.assertEmpty()
                timers.advanceTimeBy(1, SECONDS)
                elapsedDeadline.assertFailure(TimeoutException::class.java)
                assertEquals(3, server.requestCount)
            } finally {
                resumeAdmission.countDown()
                cancel.join(5000)
                gate.dispose()
                canceledDuringAdmission.dispose()
                fresh.dispose()
                elapsedDeadline.dispose()
                disposed.dispose()
                expired.forEach { it.dispose() }
            }
        } finally {
            releaseFirst.countDown()
            releaseOther.countDown()
            held.forEach { it.dispose() }
        }
    }
}

private fun queuedPoll(client: CircleCIAPIClientV3, id: String, pollingStopped: () -> Boolean) =
    RunPollContext.wrap(id, pollingStopped, client::getRun)

private fun endedAsyncRun() = MockResponse(body = """{"data":{"id":"run-id","attributes":{"phase":"ended"}}}""")
