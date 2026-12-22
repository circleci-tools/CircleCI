package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object RunPollingConcurrencySpec : Spek({
    val modes = listOf("synchronous", "asynchronous")
    modes.flatMap { mode -> listOf(false, true).map { forwarded -> mode to forwarded } }.forEach { (mode, forwarded) ->
        val decorator = if (forwarded) "forwarded" else "direct"
        test("a memoized cold $decorator $mode request uses each wait's deadline") {
            MockWebServer().use { server ->
                server.enqueue(queuedRun())
                server.enqueue(endedRun())
                server.enqueue(endedRun())
                server.start()
                val baseUrl = server.url("/api/").toString()
                val api = if (mode == "asynchronous") CircleCIAPIClient.async("test-token", baseUrl)
                else CircleCIAPIClient("test-token", baseUrl)
                val delegate = api.clientV3()
                val client = object : CircleCIAPIClientV3 by delegate {
                    private val requests = mutableMapOf<String, Observable<RunResponse>>()

                    override fun getRun(id: String): Observable<RunResponse> =
                        requests.getOrPut(id) {
                            if (forwarded) {
                                forwardRunPoll(id, Schedulers.single()) { delegate.getRun(String(id.toCharArray())) }
                            } else {
                                delegate.getRun(id)
                            }
                        }
                }
                val id = "run-id"
                val timers = TestScheduler()
                val first = client.waitForRun(id, 1.minutes, 1.seconds, Schedulers.trampoline(), timers).test()
                try {
                    assertEquals("/api/v3/runs/$id", server.takeRequest(5, SECONDS)?.target)
                    timers.advanceTimeBy(1, SECONDS)
                    first.assertFailure(TimeoutException::class.java)
                } finally {
                    first.dispose()
                }

                val second = client.waitForRun(id, 1.minutes, 5.seconds).test()
                try {
                    second.awaitDone(5, SECONDS).assertComplete().assertValue { it.data.attributes.phase == "ended" }
                    assertEquals("/api/v3/runs/$id", server.takeRequest(5, SECONDS)?.target)
                } finally {
                    second.dispose()
                }

                client.getRun(id).test().awaitDone(5, SECONDS).assertComplete().assertValueCount(1)
                assertEquals("/api/v3/runs/$id", server.takeRequest(5, SECONDS)?.target)
            }
        }
    }

    test("forwarding outside a poll keeps the requested I/O scheduler") {
        forwardRunPoll("snapshot", Schedulers.io()) {
            assertTrue(Thread.currentThread().name.startsWith("RxCachedThreadScheduler-"))
            assertNull(RunPollContext.stopConditionFor("snapshot"))
            Observable.empty()
        }.test().awaitDone(5, SECONDS).assertResult()
    }

    test("forwarding can resolve a poll by ID identity after a scheduler switch") {
        val id = "run-id"
        val subscriptions = TestScheduler()
        val pollingStopped = { false }
        val poll = RunPollContext.wrap(id, pollingStopped) { pollId ->
            Observable.defer {
                forwardRunPoll(pollId, subscriptions) {
                    assertTrue(RunPollContext.stopConditionFor(id) === pollingStopped)
                    Observable.empty()
                }
            }.subscribeOn(subscriptions)
        }.test()
        subscriptions.triggerActions()
        poll.assertResult()
    }

    test("concurrent waits repeat and time out while the application single scheduler is blocked") {
        val taskStarted = CountDownLatch(1)
        val releaseTask = CountDownLatch(1)
        val task = Schedulers.single().scheduleDirect {
            taskStarted.countDown()
            releaseTask.await()
        }
        try {
            assertTrue(taskStarted.await(5, SECONDS))
            MockWebServer().use { server ->
                val ids = listOf("first", "second")
                val repeatedPolls = ids.associate { "/api/v3/runs/$it" to CountDownLatch(2) }
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        repeatedPolls.getValue(request.target).countDown()
                        return queuedRun(request.target.substringAfterLast('/'))
                    }
                }
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()
                val waits = ids.map { client.waitForRun(it, 20.milliseconds, 2.seconds).test() }
                try {
                    repeatedPolls.values.forEach { assertTrue(it.await(5, SECONDS)) }
                    waits.forEach { it.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java) }
                } finally {
                    waits.forEach { it.dispose() }
                }
            }
        } finally {
            releaseTask.countDown()
            task.dispose()
        }
    }

    test("direct, scheduler-switching, and ID-copying synchronous polls share eight slots") {
        withLockedRxJavaPlugins {
            val releaseFirst = CountDownLatch(1)
            val releaseOthers = CountDownLatch(1)
            val heldTargets = (0 until SYNCHRONOUS_POLL_LIMIT).map { "/api/v3/runs/held-$it" }
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        when (request.target) {
                            heldTargets.first() -> releaseFirst.await(15, SECONDS)
                            in heldTargets -> releaseOthers.await(15, SECONDS)
                        }
                        return endedRun(request.target.substringAfterLast('/'))
                    }
                }
                server.start()
                val baseUrl = server.url("/api/").toString()
                val client = CircleCIAPIClient("test-token", baseUrl).clientV3()
                val asynchronous = CircleCIAPIClient.async("test-token", baseUrl).clientV3()
                val delegate = CircleCIAPIClient("test-token", baseUrl).clientV3()
                val decorated = switchSubscriptionThread(delegate, Schedulers.io())
                val clients = listOf(client, decorated)
                val held = (0 until SYNCHRONOUS_POLL_LIMIT).map {
                    clients[it % clients.size].waitForRun("held-$it", 1.minutes, 1.minutes).test()
                }
                try {
                    val targets = held.map { server.takeRequest(5, SECONDS)?.target }.toSet()
                    assertEquals(heldTargets.toSet(), targets)

                    val requests = Schedulers.trampoline()
                    val subscriptions = Schedulers.single()
                    val copyingClient = object : CircleCIAPIClientV3 by delegate {
                        override fun getRun(id: String): Observable<RunResponse> =
                            forwardRunPoll(id, subscriptions) { delegate.getRun(String(id.toCharArray())) }
                    }
                    val queued = CountDownLatch(1)
                    val timers = TestScheduler()
                    val now = AtomicLong()
                    val expired = copyingClient.waitForRun(
                        "expired", 1.minutes, 1.seconds, requests, timers, nanoTime = now::get
                    ).test()
                    val disposed = copyingClient.waitForRun("disposed", 1.minutes, 1.minutes, requests, timers).test()
                    val activeId = "active"
                    val active = copyingClient.waitForRun(activeId, 1.minutes, 1.minutes, requests, timers).test()
                    try {
                        subscriptions.scheduleDirect { queued.countDown() }
                        assertTrue(queued.await(5, SECONDS))
                        disposed.dispose()
                        now.set(1.seconds.inWholeNanoseconds)
                        assertNull(server.takeRequest(200, MILLISECONDS))

                        copyingClient.getRun(activeId).test().awaitDone(5, SECONDS)
                            .assertComplete().assertNoErrors().assertValueCount(1)
                        assertEquals("/api/v3/runs/active", server.takeRequest(5, SECONDS)?.target)

                        delegate.getRun(activeId).test().assertComplete().assertNoErrors().assertValueCount(1)
                        assertEquals("/api/v3/runs/active", server.takeRequest(5, SECONDS)?.target)

                        asynchronous.waitForRun("async", 1.minutes, 5.seconds).test()
                            .awaitDone(5, SECONDS)
                            .assertComplete().assertNoErrors().assertValueCount(1)
                        assertEquals("/api/v3/runs/async", server.takeRequest(5, SECONDS)?.target)

                        releaseFirst.countDown()
                        assertEquals("/api/v3/runs/active", server.takeRequest(5, SECONDS)?.target)
                        active.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                        expired.assertEmpty()
                        timers.advanceTimeBy(1, SECONDS)
                        expired.assertFailure(TimeoutException::class.java)
                        disposed.assertEmpty()
                        assertNull(server.takeRequest(200, MILLISECONDS))
                    } finally {
                        expired.dispose()
                        disposed.dispose()
                        active.dispose()
                    }
                } finally {
                    releaseFirst.countDown()
                    releaseOthers.countDown()
                    held.forEach { it.dispose() }
                }
            }
        }
    }

    test("run and workflow polls share a bounded queue and release cancelled and expired slots") {
        val releaseFirst = CountDownLatch(1)
        val releaseOthers = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    when {
                        request.target == "/api/v3/runs/held-0" -> releaseFirst.await(15, SECONDS)
                        request.target.startsWith("/api/v3/runs/held-") -> releaseOthers.await(15, SECONDS)
                        request.target.startsWith("/api/v2/workflow/") ->
                            return MockResponse(body = """{"id":"next","status":"success"}""")
                    }
                    return endedRun(request.target.substringAfterLast('/'))
                }
            }
            server.start()
            val baseUrl = server.url("/api/").toString()
            val runs = CircleCIAPIClient("test-token", baseUrl).clientV3()
            val workflows = CircleCIAPIClient("test-token", baseUrl).clientV2()
            val held = List(SYNCHRONOUS_POLL_LIMIT) { runs.waitForRun("held-$it", 1.minutes, 1.minutes).test() }
            val timers = TestScheduler()
            val requests = Schedulers.trampoline()
            val queued = CompositeDisposable()
            val disposal = TestScheduler()
            fun runPoll(id: String) = runs.waitForRun(id, 1.minutes, 1.minutes, requests, timers).test().also(queued::add)
            fun workflow(id: String) = workflows.waitForWorkflow(id, 1.minutes, 1.minutes, requests, timers).test().also(queued::add)
            try {
                repeat(held.size) { assertTrue(server.takeRequest(5, SECONDS) != null) }
                val disposed = runs.waitForRun("disposed", 1.minutes, 1.minutes, requests, timers, disposal).test()
                queued.add(disposed)
                val expired = workflows.waitForWorkflow("expired", 1.minutes, 1.seconds, requests, timers).test()
                queued.add(expired)
                val pending = List(PENDING_POLL_LIMIT - 2) { if (it % 2 == 0) runPoll("run-$it") else workflow("wf-$it") }
                pending.forEach { it.assertEmpty() }
                assertAdmissionWorkerRetries(runs.waitForRun("retry", 1.minutes, 1.minutes))
                assertBlockingRetries(runs.waitForRun("retry", 1.minutes, 1.minutes))
                assertBlockingRetries(workflows.waitForWorkflow("retry", 1.minutes, 1.minutes))
                assertBoundedRejections(polling = true) {
                    if (it % 2 == 0) runs.waitForRun("burst-$it", 1.minutes, 1.minutes)
                    else workflows.waitForWorkflow("burst-$it", 1.minutes, 1.minutes)
                }
                val forwarded = object : CircleCIAPIClientV3 by runs {
                    override fun getRun(id: String) =
                        forwardRunPoll(id, Schedulers.io()) { runs.getRun(String(id.toCharArray())) }
                }
                assertBlockingRetries(forwarded.waitForRun("retry", 1.minutes, 1.minutes))
                assertBoundedRejections(polling = true, forwarded = true) {
                    forwarded.waitForRun("forwarded-$it", 1.minutes, 1.minutes)
                }
                runPoll("excess").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)
                workflow("excess").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)
                CircleCIAPIClient.async("test-token", baseUrl).clientV3().waitForRun("async", 1.minutes, 5.seconds)
                    .test().awaitDone(5, SECONDS).assertComplete()
                assertEquals("/api/v3/runs/async", server.takeRequest(5, SECONDS)?.target)

                disposed.dispose()
                val next = workflow("next").assertEmpty()
                runPoll("still-full").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)
                timers.advanceTimeBy(1, SECONDS)
                expired.assertFailure(TimeoutException::class.java)
                val replacement = runPoll("replacement").assertEmpty()
                workflow("full-again").awaitDone(5, SECONDS).assertFailure(RejectedExecutionException::class.java)

                pending.forEach { it.dispose() }
                replacement.dispose()
                releaseFirst.countDown()
                next.awaitDone(5, SECONDS).assertComplete()
                assertEquals("/api/v2/workflow/next", server.takeRequest(5, SECONDS)?.target)
                assertNull(server.takeRequest(200, MILLISECONDS))
            } finally {
                queued.dispose()
                disposal.triggerActions()
                releaseFirst.countDown()
                releaseOthers.countDown()
                held.forEach { it.awaitDone(5, SECONDS).dispose() }
            }
        }
    }

    test("an independent getRun with an equal ID stays synchronous while all poll slots are occupied") {
        val releasePolls = CountDownLatch(1)
        val heldTargets = (0 until SYNCHRONOUS_POLL_LIMIT).map { "/api/v3/runs/held-$it" }
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target in heldTargets) releasePolls.await(15, SECONDS)
                    return endedRun(request.target.substringAfterLast('/'))
                }
            }
            server.start()
            val delegate = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()
            val snapshotId = String("polled".toCharArray())
            val decorated = object : CircleCIAPIClientV3 by delegate {
                override fun getRun(id: String): Observable<RunResponse> {
                    assertEquals(id, snapshotId)
                    assertTrue(id !== snapshotId)
                    delegate.getRun(snapshotId).test().assertComplete().assertNoErrors().assertValueCount(1)
                    val otherId = "other"
                    forwardRunPoll(otherId) { delegate.getRun(otherId) }
                        .test().assertComplete().assertNoErrors().assertValueCount(1)
                    return forwardRunPoll(snapshotId) {
                        delegate.getRun(otherId).test().assertComplete().assertNoErrors().assertValueCount(1)
                        delegate.getRun(snapshotId)
                    }
                }
            }

            val held = heldTargets.map { delegate.waitForRun(it.substringAfterLast('/'), 1.minutes, 1.minutes).test() }
            try {
                assertEquals(heldTargets.toSet(), held.map { server.takeRequest(5, SECONDS)?.target }.toSet())

                val polled = decorated.waitForRun("polled", 1.minutes, 1.minutes).test()
                try {
                    assertEquals("/api/v3/runs/polled", server.takeRequest(5, SECONDS)?.target)
                    repeat(2) {
                        assertEquals("/api/v3/runs/other", server.takeRequest(5, SECONDS)?.target)
                    }
                    assertNull(server.takeRequest(200, MILLISECONDS))
                    releasePolls.countDown()
                    polled.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                    assertEquals("/api/v3/runs/polled", server.takeRequest(5, SECONDS)?.target)
                } finally {
                    polled.dispose()
                }
            } finally {
                releasePolls.countDown()
                held.forEach { it.awaitDone(5, SECONDS).dispose() }
            }
        }
    }

    test("poll notifications reserve bounded capacity before polling") {
        MockWebServer().use { server ->
            repeat(32) { server.enqueue(endedRun()) }
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()
            assertBoundedNotifications(pollNotifications, server, 32) {
                client.waitForRun("run-id", 1.minutes, 1.minutes).map { "ok" }.toObservable()
            }
        }
    }

    test("a blocked success callback leaves a poll worker free for another wait") {
        val calledBack = CountDownLatch(SYNCHRONOUS_POLL_LIMIT)
        val releaseCallback = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = endedRun(request.target.substringAfterLast('/'))
            }
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()
            val held = (0 until SYNCHRONOUS_POLL_LIMIT).map {
                client.waitForRun("ended-$it", 1.minutes, 1.minutes)
                    .doOnSuccess {
                        calledBack.countDown()
                        releaseCallback.await(15, SECONDS)
                    }
                    .test()
            }
            try {
                repeat(SYNCHRONOUS_POLL_LIMIT) { server.takeRequest(5, SECONDS) }
                assertTrue(calledBack.await(5, SECONDS))

                val other = client.waitForRun("other", 1.minutes, 1.minutes).test()
                try {
                    assertEquals("/api/v3/runs/other", server.takeRequest(5, SECONDS)?.target)
                    other.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                } finally {
                    other.dispose()
                }
            } finally {
                releaseCallback.countDown()
                held.forEach { it.awaitDone(5, SECONDS) }
            }
        }
    }

    test("a blocked HTTP error callback leaves a poll worker free for another wait") {
        val calledBack = CountDownLatch(SYNCHRONOUS_POLL_LIMIT)
        val releaseCallback = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.target == "/api/v3/runs/other") endedRun(request.target.substringAfterLast('/')) else MockResponse(code = 500)
            }
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()
            val held = (0 until SYNCHRONOUS_POLL_LIMIT).map {
                client.waitForRun("failing-$it", 1.minutes, 1.minutes)
                    .doOnError {
                        calledBack.countDown()
                        releaseCallback.await(15, SECONDS)
                    }
                    .test()
            }
            try {
                repeat(SYNCHRONOUS_POLL_LIMIT) { server.takeRequest(5, SECONDS) }
                assertTrue(calledBack.await(5, SECONDS))

                val other = client.waitForRun("other", 1.minutes, 1.minutes).test()
                try {
                    assertEquals("/api/v3/runs/other", server.takeRequest(5, SECONDS)?.target)
                    other.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                } finally {
                    other.dispose()
                }
            } finally {
                releaseCallback.countDown()
                held.forEach { it.awaitDone(5, SECONDS) }
            }
        }
    }

    test("a blocked timeout handler leaves another wait free to repeat and time out") {
        val handlerEntered = CountDownLatch(1)
        val releaseHandler = CountDownLatch(1)
        val otherPolls = CountDownLatch(2)
        val client = object : CircleCIAPIClientV3 by CircleCIAPIClient("test-token").clientV3() {
            override fun getRun(id: String) = Observable
                .just(RunResponse(RunResponse.Data(id, RunResponse.Attributes("queued", null, createdAt = "2026-11-30T00:00:00Z", number = 1L))))
                .doAfterTerminate { if (id == "other") otherPolls.countDown() }
        }

        val slow = client.waitForRun("slow", 1.minutes, 10.milliseconds)
            .doOnError {
                handlerEntered.countDown()
                releaseHandler.await()
            }
            .test()
        try {
            assertTrue(handlerEntered.await(5, SECONDS))
            val other = client.waitForRun("other", 10.milliseconds, 1.seconds).test()
            try {
                assertTrue(otherPolls.await(5, SECONDS))
                other.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
                slow.assertEmpty()
            } finally {
                other.dispose()
            }
        } finally {
            releaseHandler.countDown()
            slow.awaitDone(5, SECONDS)
        }
        slow.assertFailure(TimeoutException::class.java)
    }

    test("repeated disposals bound workers and backlog without delaying an admitted deadline") {
        val gate = DisposalGate()
        val client = object : CircleCIAPIClientV3 by CircleCIAPIClient("test-token").clientV3() {
            override fun getRun(id: String): Observable<RunResponse> = gate.source(id.toInt())
        }

        try {
            repeat(DISPOSAL_CAPACITY - 1) { index ->
                val wait = client.waitForRun(index.toString(), 1.minutes, 1.minutes).test()
                gate.awaitSubscription()
                wait.dispose()
            }
            val deadline = client.waitForRun((DISPOSAL_CAPACITY - 1).toString(), 1.minutes, 1.seconds).test()
            gate.awaitSubscription()
            deadline.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
            repeat(10) {
                client.waitForRun("999", 1.minutes, 1.minutes).test().awaitDone(5, SECONDS)
                    .assertFailure(RejectedExecutionException::class.java)
            }
            gate.assertSaturated()
        } finally {
            gate.open()
        }
        gate.assertAllDisposedOnce()
    }

    test("a blocked request disposal leaves another wait free to repeat and time out") {
        val disposalEntered = CountDownLatch(1)
        val releaseDisposal = CountDownLatch(1)
        val otherPolls = CountDownLatch(2)
        val client = object : CircleCIAPIClientV3 by CircleCIAPIClient("test-token").clientV3() {
            override fun getRun(id: String): Observable<RunResponse> =
                if (id == "slow") {
                    Observable.never<RunResponse>().doOnDispose {
                        disposalEntered.countDown()
                        releaseDisposal.await()
                    }
                } else {
                    Observable.just(RunResponse(RunResponse.Data(id, RunResponse.Attributes("queued", null))))
                        .doOnSubscribe { otherPolls.countDown() }
                }
        }

        val slow = client.waitForRun("slow", 1.minutes, 1.seconds).test()
        try {
            assertTrue(disposalEntered.await(5, SECONDS))
            val other = client.waitForRun("other", 10.milliseconds, 1.seconds).test()
            try {
                assertTrue(otherPolls.await(5, SECONDS))
                other.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
                slow.awaitDone(5, SECONDS).assertFailure(TimeoutException::class.java)
            } finally {
                other.dispose()
            }
        } finally {
            releaseDisposal.countDown()
            slow.dispose()
        }
    }

    test("a blocked synchronous repeat request leaves another wait's deadline free to fire") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(queuedRun("slow"))
            server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
            server.enqueue(queuedRun("other"))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()
            val slow = client.waitForRun("slow", 10.milliseconds, 1.minutes).test()

            try {
                repeat(2) {
                    assertEquals("/api/v3/runs/slow", server.takeRequest(5, SECONDS)?.target)
                }
                client.waitForRun("other", 1.minutes, 1.seconds).test()
                    .awaitDone(5, SECONDS)
                    .assertFailure(TimeoutException::class.java)
                assertEquals("/api/v3/runs/other", server.takeRequest(5, SECONDS)?.target)
                slow.assertEmpty()
            } finally {
                slow.dispose()
            }
        }
    }
})

private fun withLockedRxJavaPlugins(action: () -> Unit) {
    val unlock = RxJavaPlugins::class.java.getDeclaredMethod("unlock").apply { isAccessible = true }
    RxJavaPlugins.lockdown()
    try {
        action()
    } finally {
        unlock.invoke(null)
    }
}

private fun switchSubscriptionThread(delegate: CircleCIAPIClientV3, scheduler: Scheduler): CircleCIAPIClientV3 =
    object : CircleCIAPIClientV3 by delegate {
        override fun getRun(id: String): Observable<RunResponse> =
            Observable.defer { delegate.getRun(id) }.subscribeOn(scheduler)
    }

private fun queuedRun(id: String = "run-id") = MockResponse(body = """{"data":{"id":"$id","attributes":{"phase":"queued"}}}""")

private fun endedRun(id: String = "run-id") = MockResponse(body = """{"data":{"id":"$id","attributes":{"phase":"ended"}}}""")
