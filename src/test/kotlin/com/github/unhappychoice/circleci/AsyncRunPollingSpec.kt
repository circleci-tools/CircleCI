package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object AsyncRunPollingSpec : Spek({
    test("expired and disposed async polls stay out of a saturated HTTP dispatcher") {
        val releaseFirst = CountDownLatch(1)
        val releaseOther = CountDownLatch(1)
        val dispatcher = okhttp3.Dispatcher().apply { maxRequestsPerHost = 2 }
        val transport = OkHttpClient.Builder().dispatcher(dispatcher).build()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    when (request.target) {
                        "/api/v3/runs/held-first" -> releaseFirst.await(10, SECONDS)
                        "/api/v3/runs/held-other" -> releaseOther.await(10, SECONDS)
                    }
                    return endedAsyncRun()
                }
            }
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV3()
            val held = listOf("held-first", "held-other").map { client.getRun(it).test() }
            try {
                assertEquals(setOf("/api/v3/runs/held-first", "/api/v3/runs/held-other"), held.map {
                    server.takeRequest(5, SECONDS)?.target
                }.toSet())

                val timers = TestScheduler()
                val requests = Schedulers.trampoline()
                val expired = List(20) {
                    client.waitForRun("expired-$it", 1.minutes, 1.seconds, requests, timers).test()
                }
                val disposed = client.waitForRun("disposed", 1.minutes, 1.minutes, requests, timers).test()
                val fresh = client.waitForRun("fresh", 1.minutes, 1.minutes, requests, timers).test()
                try {
                    disposed.dispose()
                    timers.advanceTimeBy(1, SECONDS)
                    expired.forEach { it.assertFailure(TimeoutException::class.java) }
                    assertEquals(2, dispatcher.runningCallsCount())
                    assertTrue(dispatcher.queuedCalls().isEmpty())
                    fresh.assertEmpty()

                    releaseFirst.countDown()
                    assertEquals("/api/v3/runs/fresh", server.takeRequest(5, SECONDS)?.target)
                    fresh.awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValueCount(1)
                    disposed.assertEmpty()
                    assertEquals(3, server.requestCount)
                } finally {
                    fresh.dispose()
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

private fun endedAsyncRun() = MockResponse(body = """{"data":{"id":"run-id","attributes":{"phase":"ended"}}}""")
