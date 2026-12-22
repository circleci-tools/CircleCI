package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.request.TriggerRunRequest
import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import io.reactivex.rxjava3.subjects.PublishSubject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

object RunPollingSpec : Spek({
    mapOf("zero" to Duration.ZERO, "a negative duration" to (-1).seconds, "infinity" to Duration.INFINITE)
        .forEach { (name, duration) ->
            test("rejects $name as the poll interval before requesting a run") {
                val client = RunPollingClient()
                val error = assertThrows(IllegalArgumentException::class.java) {
                    client.waitForRun("run-id", duration, 10.seconds)
                }
                assertEquals("Poll interval must be positive and finite", error.message)
                assertTrue(client.requestedIds.isEmpty())
            }

            test("rejects $name as the timeout before requesting a run") {
                val client = RunPollingClient()
                val error = assertThrows(IllegalArgumentException::class.java) {
                    client.waitForRun("run-id", 2.seconds, duration)
                }
                assertEquals("Timeout must be positive and finite", error.message)
                assertTrue(client.requestedIds.isEmpty())
            }
        }

    test("polls sequentially and returns the ended response even after an earlier outcome") {
        val scheduler = TestScheduler()
        val first = PublishSubject.create<RunResponse>()
        val ended = runResponse("ended", "failed")
        val client = RunPollingClient(first, Observable.just(ended))
        val result = client.waitForRun("run-id", 2.seconds, 20.seconds, scheduler, scheduler).test()

        scheduler.advanceTimeBy(5, SECONDS)
        assertEquals(listOf("run-id"), client.requestedIds)
        first.onNext(runResponse("started", "succeeded"))
        result.assertEmpty()
        first.onComplete()
        scheduler.advanceTimeBy(1, SECONDS)
        assertEquals(listOf("run-id"), client.requestedIds)
        scheduler.advanceTimeBy(1, SECONDS)
        result.assertResult(ended)
        scheduler.advanceTimeBy(30, SECONDS)
        assertEquals(listOf("run-id", "run-id"), client.requestedIds)
    }

    test("times out at the overall deadline and disposes the active request") {
        val scheduler = TestScheduler()
        val active = PublishSubject.create<RunResponse>()
        val client = RunPollingClient(Observable.just(runResponse("queued")), active)
        val result = client.waitForRun("run-id", 2.seconds, 5.seconds, scheduler, scheduler).test()

        scheduler.advanceTimeBy(4, SECONDS)
        result.assertEmpty()
        assertTrue(active.hasObservers())
        scheduler.advanceTimeBy(1, SECONDS)
        result.assertFailure(TimeoutException::class.java)
        assertFalse(active.hasObservers())
        scheduler.advanceTimeBy(10, SECONDS)
        assertEquals(2, client.requestedIds.size)
    }

    test("disposing prevents the next poll while upstream cancellation is queued") {
        val scheduler = TestScheduler()
        val cancellation = TestScheduler()
        val client = RunPollingClient(Observable.just(runResponse("queued")))
        val result = client.waitForRun(
            "run-id", 2.seconds, 10.seconds, scheduler, scheduler,
            timeoutScheduler = cancellation
        ).test()

        scheduler.triggerActions()
        result.dispose()
        scheduler.advanceTimeBy(2, SECONDS)
        result.assertEmpty()
        assertEquals(listOf("run-id"), client.requestedIds)
        cancellation.triggerActions()
    }

    test("an expired queued poll does not start while the timeout timer is delayed") {
        val requests = TestScheduler()
        val timers = TestScheduler()
        val client = RunPollingClient()
        var now = 0L
        val observer = client.waitForRun(
            "run-id", 2.seconds, 5.seconds, requests, timers,
            nanoTime = { now }
        ).test()
        now = 5.seconds.inWholeNanoseconds
        requests.triggerActions()
        observer.assertEmpty()
        timers.advanceTimeBy(5, SECONDS)
        requests.triggerActions()
        observer.assertFailure(TimeoutException::class.java)
        assertTrue(client.requestedIds.isEmpty())
    }

    val responseTimeout = 5.seconds
    mapOf("at" to responseTimeout, "after" to 6.seconds).forEach { (boundary, elapsed) ->
        test("rejects an ended response $boundary the deadline while the timeout timer is delayed") {
            val requests = TestScheduler()
            val timers = TestScheduler()
            val active = PublishSubject.create<RunResponse>()
            val client = RunPollingClient(active)
            var now = 0L
            val observer = client.waitForRun(
                "run-id", 2.seconds, responseTimeout, requests, timers,
                nanoTime = { now }
            ).test()

            requests.triggerActions()
            assertTrue(active.hasObservers())
            now = elapsed.inWholeNanoseconds
            active.onNext(runResponse("ended"))
            requests.triggerActions()

            observer.assertFailure(TimeoutException::class.java)
            assertFalse(active.hasObservers())
        }
    }

    test("accepts an ended response just before the deadline") {
        val requests = TestScheduler()
        val timers = TestScheduler()
        val active = PublishSubject.create<RunResponse>()
        val client = RunPollingClient(active)
        var now = 0L
        val observer = client.waitForRun(
            "run-id", 2.seconds, 5.seconds, requests, timers,
            nanoTime = { now }
        ).test()

        requests.triggerActions()
        assertTrue(active.hasObservers())
        now = 5.seconds.inWholeNanoseconds - 1
        val ended = runResponse("ended")
        active.onNext(ended)
        now++
        requests.triggerActions()

        observer.assertResult(ended)
    }

    mapOf(
        "before" to responseTimeout.inWholeNanoseconds - 1,
        "at" to responseTimeout.inWholeNanoseconds,
        "after" to 6.seconds.inWholeNanoseconds
    ).forEach { (boundary, elapsed) ->
        test("handles an HTTP 429 $boundary the deadline while the timeout timer is delayed") {
            val requests = TestScheduler()
            val timers = TestScheduler()
            val active = PublishSubject.create<RunResponse>()
            val client = RunPollingClient(active)
            val error = HttpException(Response.error<RunResponse>(429, "".toResponseBody()))
            var now = 0L
            val observer = client.waitForRun(
                "run-id", 2.seconds, responseTimeout, requests, timers,
                nanoTime = { now }
            ).test()

            requests.triggerActions()
            assertTrue(active.hasObservers())
            now = elapsed
            active.onError(error)
            now = 6.seconds.inWholeNanoseconds
            requests.triggerActions()

            if (boundary == "before") {
                observer.assertError { it === error }.assertNoValues()
            } else {
                observer.assertFailure(TimeoutException::class.java)
            }
        }
    }

    test("surfaces an HTTP 429 immediately") {
        val scheduler = TestScheduler()
        val error = HttpException(Response.error<RunResponse>(429, "".toResponseBody()))
        val client = RunPollingClient(Observable.error(error))
        val result = client.waitForRun("run-id", 2.seconds, 10.seconds, scheduler, scheduler).test()

        scheduler.triggerActions()
        result.assertError(error).assertNoValues()
        scheduler.advanceTimeBy(20, SECONDS)
        assertEquals(listOf("run-id"), client.requestedIds)
    }

    listOf(
        Triple("missing data", "{}", "ID"),
        Triple("null data", """{"data":null}""", "ID"),
        Triple("missing attributes", """{"data":{"id":"run-id"}}""", "phase"),
        Triple("null attributes", """{"data":{"id":"run-id","attributes":null}}""", "phase")
    ).forEach { (name, body, field) ->
        listOf("synchronous", "asynchronous").forEach { mode ->
            test("$mode polling fails after one request for $name") {
                MockWebServer().use { server ->
                    server.enqueue(MockResponse(body = body))
                    server.start()
                    val baseUrl = server.url("/api/").toString()
                    val api = if (mode == "asynchronous") CircleCIAPIClient.async("test-token", baseUrl)
                    else CircleCIAPIClient("test-token", baseUrl)

                    api.clientV3().waitForRun("run-id", 100.milliseconds, 2.seconds).test()
                        .awaitDone(5, SECONDS).assertError {
                            it is IllegalStateException && it.message == "Run run-id response must contain a non-blank $field"
                        }.assertNoValues()
                    assertEquals(1, server.requestCount)
                }
            }
        }
    }

    test("rejects a null phase in a run response supplied by a custom client") {
        val scheduler = TestScheduler()
        val response = runResponse("started")
        response.data.attributes.javaClass.getDeclaredField("phase").apply {
            isAccessible = true
            set(response.data.attributes, null)
        }
        val client = RunPollingClient(Observable.just(response))
        val result = client.waitForRun("run-id", 2.seconds, 10.seconds, scheduler, scheduler).test()

        scheduler.triggerActions()
        result.assertError {
            it is IllegalStateException && it.message == "Run run-id response must contain a non-blank phase"
        }.assertNoValues()
        assertEquals(listOf("run-id"), client.requestedIds)
    }

    test("a nested wait restores the outer deadline before a synchronous poll is scheduled") {
        val timers = TestScheduler()
        val requests = Schedulers.trampoline()
        val timeout = 5.seconds
        val now = AtomicLong()
        val deadlineChecked = CountDownLatch(1)
        val ended = runResponse("ended", id = "nested")
        val delegate = RunPollingClient(Observable.just(ended))
        val synchronous = SynchronousV3Client(delegate)
        val decorated = object : CircleCIAPIClientV3 by synchronous {
            override fun getRun(id: String): Observable<RunResponse> {
                RunPollingClient(Observable.just(ended))
                    .waitForRun("nested", 2.seconds, timeout, requests, timers)
                    .test().assertResult(ended)
                return synchronous.getRun(id).also { now.set(timeout.inWholeNanoseconds) }
            }
        }
        val observer = decorated.waitForRun(
            "outer", 2.seconds, timeout, requests, timers,
            nanoTime = { now.get().also { if (it > 0) deadlineChecked.countDown() } }
        ).test()

        try {
            assertTrue(deadlineChecked.await(5, SECONDS))
            observer.assertEmpty()
            timers.advanceTimeBy(5, SECONDS)
            observer.assertFailure(TimeoutException::class.java)
            assertTrue(delegate.requestedIds.isEmpty())
        } finally {
            observer.dispose()
        }
    }
})

private class RunPollingClient(vararg responses: Observable<RunResponse>) : CircleCIAPIClientV3 {
    val requestedIds = mutableListOf<String>()
    private val pendingResponses = responses.iterator()

    override fun listOrganizationProjects(organizationId: String, pageSize: Int?, cursor: String?): Observable<ProjectListResponse> =
        error("Unexpected listOrganizationProjects call")

    override fun listFollowedProjects(pageSize: Int?, cursor: String?): Observable<ProjectListResponse> =
        error("Unexpected listFollowedProjects call")

    override fun triggerRun(request: TriggerRunRequest, projectId: String?): Observable<TriggerRunResponse> =
        error("Unexpected triggerRun call")

    override fun listProjectRuns(projectId: String, pageSize: Int?, cursor: String?): Observable<RunListResponse> =
        error("Unexpected listProjectRuns call")

    override fun listMyRuns(pageSize: Int?, cursor: String?): Observable<RunListResponse> =
        error("Unexpected listMyRuns call")

    override fun getRun(id: String): Observable<RunResponse> {
        requestedIds.add(id)
        return pendingResponses.next()
    }
}

private fun runResponse(phase: String, outcome: String? = null, id: String = "run-id") =
    RunResponse(RunResponse.Data(id, RunResponse.Attributes(phase, outcome, createdAt = "2026-11-30T00:00:00Z", number = 1L)))
