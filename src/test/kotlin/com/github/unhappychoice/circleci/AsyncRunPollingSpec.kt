package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object AsyncRunPollingSpec : Spek({
    listOf(204, 205).forEach { code ->
        test("async waitForRun fails after one request on HTTP $code") {
            MockWebServer().use { server ->
                server.enqueue(MockResponse(code = code))
                server.enqueue(endedAsyncRun())
                server.start()
                val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV3()

                client.waitForRun("run-id", 10.milliseconds, 5.seconds).test().awaitDone(10, SECONDS)
                    .assertFailure(IllegalStateException::class.java)
                assertEquals(1, server.requestCount)
            }
        }
    }

    test("async waitForRun polls until a running run reaches ended") {
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = """{"data":{"id":"run-id","attributes":{"phase":"running"}}}"""))
            server.enqueue(endedAsyncRun())
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV3()

            client.waitForRun("run-id", 10.milliseconds, 5.seconds).test().awaitDone(10, SECONDS)
                .assertComplete().assertNoErrors().assertValue { it.data.attributes.phase == "ended" }
            assertEquals(2, server.requestCount)
        }
    }

    test("nested async poll scopes restore the outer stop condition after an error") {
        val outerStopped = { false }
        val innerStopped = { true }
        val failure = IOException("Poll request failed")

        withPollStopCondition(outerStopped) {
            val error = assertThrows(IOException::class.java) {
                withPollStopCondition(innerStopped) {
                    assertSame(innerStopped, pollStopCondition.get()?.isStopped)
                    throw failure
                }
            }
            assertSame(failure, error)
            assertSame(outerStopped, pollStopCondition.get()?.isStopped)
        }
        assertNull(pollStopCondition.get())
    }

    listOf("global", "per-host").forEach { limit ->
        test("expired and disposed async polls stay out of the dispatcher at its $limit limit") {
            verifySaturatedDispatcher(globalLimit = limit == "global")
        }
    }

    test("a released host slot admits waiting calls in order without advancing the retry timer") {
        val retries = TestScheduler()
        withSerialIo(retries) { io ->
            val releaseFirst = CountDownLatch(1)
            val completedCalls = CountDownLatch(3)
            val subscriptions = CompositeDisposable()
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.target == "/api/v2/pipeline/held/workflow") releaseFirst.await(10, SECONDS)
                        return if (request.target == "/api/v3/runs/first") endedAsyncRun("first")
                        else MockResponse(body = """{"items":[],"next_page_token":null}""")
                    }
                }
                server.start()
                val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString())
                val dispatcher = api.okHttpV2.dispatcher.apply {
                    maxRequestsPerHost = 1
                    idleCallback = Runnable { completedCalls.countDown() }
                }
                val v2 = api.clientV2()
                try {
                    v2.getPipelineWorkflows("held").test().also(subscriptions::add)
                    assertEquals("/api/v2/pipeline/held/workflow", server.takeRequest(5, SECONDS)?.target)
                    val poll = api.clientV3().waitForRun(
                        "first", 1.minutes, 1.minutes, Schedulers.trampoline(), TestScheduler()
                    ).test().also(subscriptions::add)
                    awaitIo(io)
                    val next = v2.getPipelineWorkflows("next").test().also(subscriptions::add)
                    awaitIo(io)
                    retries.advanceTimeBy(25, MILLISECONDS)
                    assertEquals(1, dispatcher.runningCallsCount())
                    assertTrue(dispatcher.queuedCalls().isEmpty())
                    releaseFirst.countDown()

                    assertEquals("/api/v3/runs/first", server.takeRequest(5, SECONDS)?.target)
                    assertEquals("/api/v2/pipeline/next/workflow", server.takeRequest(5, SECONDS)?.target)
                    poll.awaitDone(5, SECONDS).assertComplete().assertValueCount(1)
                    next.awaitDone(5, SECONDS).assertComplete().assertValueCount(1)

                    // The dispatcher is idle while the retry timer is still pending.
                    assertTrue(completedCalls.await(5, SECONDS))
                    val fresh = v2.getPipelineWorkflows("fresh").test().also(subscriptions::add)
                    assertEquals("/api/v2/pipeline/fresh/workflow", server.takeRequest(5, SECONDS)?.target)
                    fresh.awaitDone(5, SECONDS).assertComplete().assertValueCount(1)
                } finally {
                    releaseFirst.countDown()
                    subscriptions.dispose()
                }
            }
        }
    }

    test("async polling schedules the next request after a nonterminal response and forwards HTTP errors") {
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = """{"data":{"id":"active","attributes":{"phase":"running"}}}"""))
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

    mapOf(
        "omitted" to "{}",
        "null" to """{"phase":null}""",
        "empty" to """{"phase":""}""",
        "whitespace-only" to """{"phase":"   "}"""
    ).forEach { (name, attributes) ->
        test("async polling fails after one request when the run phase is $name") {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse(body = """{"data":{"id":"run-id","attributes":$attributes}}""")
                }
                server.start()
                val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV3()
                val wait = client.waitForRun("run-id", 100.milliseconds, 2.seconds).test()
                try {
                    wait.awaitDone(5, SECONDS).assertError {
                        it is IllegalStateException && it.message == "Run run-id response must contain a non-blank phase"
                    }.assertNoValues()
                    assertEquals(1, server.requestCount)
                } finally {
                    wait.dispose()
                }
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
            val calls = AsyncCallQueue(256, transport.dispatcher).callFactory(transport)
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

    test("canceling an in-flight poll leaves spare capacity available to another API version") {
        val cancellation = GatedCancellation()
        val releaseResponse = CountDownLatch(1)
        val transport = OkHttpClient.Builder().eventListener(cancellation).build()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target == "/api/v2/pipeline/next/workflow") return MockResponse(body = """{"items":[]}""")
                    releaseResponse.await(15, SECONDS)
                    return endedAsyncRun(request.target.substringAfterLast('/'))
                }
            }
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)
            val wait = client.clientV3().waitForRun("active", 1.minutes, 1.minutes).test()
            try {
                assertEquals("/api/v3/runs/active", server.takeRequest(5, SECONDS)?.target)
                wait.dispose()
                assertTrue(cancellation.entered.await(5, SECONDS))
                val next = client.clientV2().getPipelineWorkflows("next").test()
                assertEquals("/api/v2/pipeline/next/workflow", server.takeRequest(5, SECONDS)?.target)
                next.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
                wait.assertEmpty()
            } finally {
                cancellation.release.countDown()
                wait.dispose()
                releaseResponse.countDown()
            }
        }
    }

    test("dispatcher completion promotes a waiting request while an expired poll blocks in cancellation") {
        val queue = AsyncCallQueue(2)
        queue.dispatcher.maxRequests = 1
        val cancellation = GatedCancellation()
        val transport = OkHttpClient.Builder().dispatcher(queue.dispatcher).eventListener(cancellation).build()
        val calls = queue.callFactory(transport)
        val releaseFirst = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target == "/held") releaseFirst.await(15, SECONDS)
                    return MockResponse()
                }
            }
            server.start()
            fun newCall(path: String) = calls.newCall(Request.Builder().url(server.url(path)).build())
            val callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            }
            try {
                newCall("/held").enqueue(callback)
                assertEquals("/held", server.takeRequest(5, SECONDS)?.target)
                newCall("/next").enqueue(callback)
                val expired = withPollStopCondition({ true }) { newCall("/expired") }
                val admission = CompletableFuture.runAsync { expired.enqueue(callback) }
                assertTrue(cancellation.entered.await(5, SECONDS))
                assertTrue(expired.isCanceled())
                releaseFirst.countDown()
                assertEquals("/next", server.takeRequest(5, SECONDS)?.target)
                cancellation.release.countDown()
                admission.get(5, SECONDS)
            } finally {
                cancellation.release.countDown()
                releaseFirst.countDown()
            }
        }
    }
})

private class GatedCancellation : EventListener() {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)

    override fun canceled(call: Call) {
        entered.countDown()
        release.await(15, SECONDS)
    }
}

private fun verifySaturatedDispatcher(globalLimit: Boolean) = withSerialIo(TestScheduler()) { io ->
    val heldWorkflowPath = "/api/v2/pipeline/held-first/workflow"
    val heldRunPath = "/api/v3/runs/held-other"
    val releaseFirst = CountDownLatch(1)
    val releaseOther = CountDownLatch(1)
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
                return endedAsyncRun(request.target.substringAfterLast('/'))
            }
        }
        server.start()
        val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString())
        val dispatcher = api.okHttpV2.dispatcher.apply {
            if (globalLimit) maxRequests = 2 else maxRequestsPerHost = 2
        }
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
            val cancellation = TestScheduler()
            val disposed = client.waitForRun(
                "disposed", 1.minutes, 1.minutes, requests, timers, timeoutScheduler = cancellation
            ).test()
            val elapsed = AtomicLong()
            val elapsedDeadline = client.waitForRun(
                "elapsed", 1.minutes, 2.seconds, requests, timers, nanoTime = elapsed::get
            ).test()
            val fresh = client.waitForRun("fresh", 1.minutes, 1.minutes, requests, timers).test()
            try {
                awaitIo(io)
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
                assertEquals("/api/v3/runs/fresh", server.takeRequest(5, SECONDS)?.target)
                fresh.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                disposed.assertEmpty()
                elapsedDeadline.assertEmpty()
                timers.advanceTimeBy(1, SECONDS)
                elapsedDeadline.assertFailure(TimeoutException::class.java)
                assertEquals(3, server.requestCount)
            } finally {
                cancellation.triggerActions()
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

internal fun withSerialIo(retries: TestScheduler? = null, test: (Scheduler) -> Unit) {
    val executor = Executors.newSingleThreadExecutor()
    val serial = Schedulers.from(executor)
    val scheduler = object : Scheduler() {
        override fun createWorker(): Worker = serial.createWorker()

        override fun scheduleDirect(run: Runnable, delay: Long, unit: TimeUnit): Disposable =
            if (delay > 0 && retries != null) retries.scheduleDirect(run, delay, unit)
            else serial.scheduleDirect(run, delay, unit)
    }
    val previous = RxJavaPlugins.getIoSchedulerHandler()
    RxJavaPlugins.setIoSchedulerHandler { scheduler }
    try {
        test(scheduler)
    } finally {
        RxJavaPlugins.setIoSchedulerHandler(previous)
        executor.shutdown()
    }
}

internal fun awaitIo(io: Scheduler) {
    // Wait for subscription and cancellation tasks scheduled before this marker.
    val marker = CountDownLatch(1)
    io.scheduleDirect { marker.countDown() }
    assertTrue(marker.await(5, SECONDS))
}

private fun queuedPoll(client: CircleCIAPIClientV3, id: String, pollingStopped: () -> Boolean) =
    RunPollContext.wrap(id, pollingStopped, client::getRun)

private fun endedAsyncRun(id: String = "run-id") = MockResponse(body = """{"data":{"id":"$id","attributes":{"phase":"ended"}}}""")
