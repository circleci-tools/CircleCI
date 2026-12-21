package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.AddSshKeyRequest
import io.reactivex.rxjava3.core.Completable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException

@Suppress("DEPRECATION")
object CoroutineExtensionsSpec : Spek({
    test("awaits a V2 Observable's single item") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"id":"user-id","login":"octocat","name":"The Octocat"}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val user = runBlocking { client.getMe().await() }

            assertEquals("octocat", user.login)
            assertEquals("GET", server.takeRequest().method)
        }
    }

    test("propagates a V3 HTTP error through the suspend wrapper") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Rate limit exceeded"}"""
            server.enqueue(MockResponse(code = 429, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()

            val error = assertThrows(HttpException::class.java) {
                runBlocking { client.getRun("run-id").await() }
            }

            assertEquals(429, error.code())
            assertEquals(body, error.response()?.errorBody()?.string())
        }
    }

    test("awaits a V3 Observable's single item") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"data":{"id":"run-id","attributes":{"phase":"ended","current_outcome":"succeeded","created_at":"2026-11-30T00:00:00Z","number":1}}}"""
            server.enqueue(MockResponse(body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV3()

            val run = runBlocking { client.getRun("run-id").await() }

            assertEquals("ended", run.data.attributes.phase)
            assertEquals("succeeded", run.data.attributes.currentOutcome)
        }
    }

    test("awaits a legacy V1 Completable's completion") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 200))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString())
            val request = AddSshKeyRequest("example.com", "test-key")

            runBlocking { client.client().addSshKey("example-org", "example-project", request).await() }

            assertEquals("POST", server.takeRequest().method)
        }
    }

    test("an already cancelled coroutine skips worker submission") {
        val submitted = awaitExecutor.taskCount
        runBlocking {
            launch {
                cancel()
                Completable.complete().await()
            }.join()
        }
        assertEquals(submitted, awaitExecutor.taskCount)
    }

    test("both awaits reject excess subscriptions while direct asynchronous calls bypass the full queue") {
        val capacity = 8
        val releaseResponses = Semaphore(0)
        val userBody = """{"id":"user-id","login":"octocat","name":"The Octocat"}"""
        MockWebServer().use { syncServer ->
            syncServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    releaseResponses.acquire()
                    return MockResponse(body = userBody)
                }
            }
            syncServer.start()
            MockWebServer().use { asyncServer ->
                asyncServer.start()
                asyncServer.enqueue(MockResponse(body = userBody))
                asyncServer.enqueue(MockResponse(code = 200))
                val syncClient = CircleCIAPIClient("test-token", syncServer.url("/api/").toString()).clientV2()
                val asyncClient = CircleCIAPIClient.async("test-token", asyncServer.url("/api/").toString())

                runBlocking {
                    val blockedCalls = List(capacity) {
                        async(start = CoroutineStart.UNDISPATCHED) { syncClient.getMe().await() }
                    }
                    try {
                        repeat(capacity) { assertEquals("GET", syncServer.takeRequest(5, SECONDS)?.method) }
                        val pending = List(AWAIT_PENDING_LIMIT) {
                            async(start = CoroutineStart.UNDISPATCHED) { syncClient.getMe().await() }
                        }
                        assertOverloaded { syncClient.getMe().await() }
                        assertOverloaded { syncClient.getMe().ignoreElements().await() }
                        pending.last().cancelAndJoin()
                        assertEquals(AWAIT_PENDING_LIMIT - 1, awaitExecutor.queue.size)
                        val replacement = async(start = CoroutineStart.UNDISPATCHED) {
                            syncClient.getMe().ignoreElements().await()
                        }
                        assertEquals(AWAIT_PENDING_LIMIT, awaitExecutor.queue.size)
                        assertOverloaded { syncClient.getMe().await() }

                        withTimeout(5_000) {
                            assertEquals("octocat", asyncClient.clientV2().getMe().await().login)
                        }
                        withTimeout(5_000) {
                            val key = AddSshKeyRequest("example.com", "test-key")
                            asyncClient.client().addSshKey("example-org", "example-project", key).await()
                        }
                        assertEquals("GET", asyncServer.takeRequest(5, SECONDS)?.method)
                        assertEquals("POST", asyncServer.takeRequest(5, SECONDS)?.method)
                        assertTrue(blockedCalls.all { it.isActive })
                        assertEquals(capacity, syncServer.requestCount)

                        pending.forEach { it.cancelAndJoin() }
                        releaseResponses.release()
                        assertEquals("GET", syncServer.takeRequest(5, SECONDS)?.method)
                        releaseResponses.release(capacity)
                        withTimeout(5_000) { replacement.await() }
                        assertEquals(capacity + 1, syncServer.requestCount)
                    } finally {
                        releaseResponses.release(capacity + AWAIT_PENDING_LIMIT)
                    }
                    withTimeout(5_000) { blockedCalls.awaitAll() }
                }
            }
        }
    }

    test("nested Observable and Completable awaits finish with all synchronous workers occupied") {
        val capacity = 8
        val barrier = CyclicBarrier(capacity)
        val userBody = """{"id":"user-id","login":"octocat","name":"The Octocat"}"""
        MockWebServer().use { server ->
            repeat(capacity * 3) { server.enqueue(MockResponse(body = userBody)) }
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val logins = runBlocking {
                withTimeout(15_000) {
                    List(capacity) {
                        async {
                            client.getMe().map {
                                barrier.await(5, SECONDS)
                                val login = runBlocking { withTimeout(5_000) { client.getMe().await().login } }
                                barrier.await(5, SECONDS)
                                runBlocking { withTimeout(5_000) { client.getMe().ignoreElements().await() } }
                                login
                            }.await()
                        }
                    }.awaitAll()
                }
            }

            assertEquals(List(capacity) { "octocat" }, logins)
            assertEquals(capacity * 3, server.requestCount)
        }
    }

    test("await cancels queued and active subscriptions while all workers are busy") {
        val capacity = 8
        val callCount = capacity + 2
        val responsePermits = Semaphore(0)
        val workers = ConcurrentHashMap<Int, Thread>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    responsePermits.acquire()
                    return MockResponse(body = """{"id":"user-id","login":"octocat","name":"The Octocat"}""")
                }
            }
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            runBlocking {
                val calls = List(callCount) { index ->
                    async(start = CoroutineStart.UNDISPATCHED) {
                        val call = client.getMe().doOnSubscribe { workers[index] = Thread.currentThread() }
                        if (index % 2 == 0) {
                            assertEquals("octocat", call.await().login)
                        } else {
                            call.ignoreElements().await()
                        }
                    }
                }
                try {
                    repeat(capacity) { assertEquals("GET", server.takeRequest(5, SECONDS)?.method) }
                    assertNull(server.takeRequest(250, MILLISECONDS))
                    assertEquals(capacity, workers.values.toSet().size)

                    val queue = awaitExecutor.queue
                    val liveQueuedCount = callCount - capacity
                    assertEquals(liveQueuedCount, queue.size)
                    repeat(3) {
                        val observable = launch(start = CoroutineStart.UNDISPATCHED) { client.getMe().await() }
                        val completable = launch(start = CoroutineStart.UNDISPATCHED) {
                            client.getMe().ignoreElements().await()
                        }
                        assertEquals(liveQueuedCount + 2, queue.size)
                        observable.cancelAndJoin()
                        assertEquals(liveQueuedCount + 1, queue.size)
                        completable.cancelAndJoin()
                        assertEquals(liveQueuedCount, queue.size)
                    }

                    val activeIndex = workers.keys.first()
                    calls[activeIndex].cancelAndJoin()
                    assertEquals("GET", server.takeRequest(5, SECONDS)?.method)
                    responsePermits.release(callCount)
                    withTimeout(5_000) { calls.filterIndexed { index, _ -> index != activeIndex }.awaitAll() }
                    assertEquals(capacity, workers.values.toSet().size)
                } finally {
                    responsePermits.release(callCount)
                }
            }
        }
    }

    test("repeated Observable and Completable cancellations share bounded disposal capacity") {
        val gate = DisposalGate()
        try {
            runBlocking {
                withTimeout(10_000) {
                    repeat(DISPOSAL_CAPACITY) { index ->
                        val job = launch(start = CoroutineStart.UNDISPATCHED) {
                            val source = gate.source<Int>(index)
                            if (index % 2 == 0) source.await() else source.ignoreElements().await()
                        }
                        gate.awaitSubscription()
                        job.cancelAndJoin()
                    }
                    repeat(10) { index ->
                        val source = gate.source<Int>(999)
                        val error = runCatching {
                            if (index % 2 == 0) source.await() else source.ignoreElements().await()
                        }.exceptionOrNull()
                        assertTrue(error is RejectedExecutionException)
                    }
                    gate.assertSaturated()
                }
            }
        } finally {
            gate.open()
        }
        gate.assertAllDisposedOnce()
    }

    test("Observable await leaves the caller dispatcher free and disposes on cancellation") {
        assertPendingRequestCanBeCancelled("GET") { client, onDispose ->
            client.clientV2().getMe().doOnDispose { onDispose() }.await()
        }
    }

    test("Completable await leaves the caller dispatcher free and disposes on cancellation") {
        assertPendingRequestCanBeCancelled("POST") { client, onDispose ->
            val request = AddSshKeyRequest("example.com", "test-key")
            client.client().addSshKey("example-org", "example-project", request).doOnDispose { onDispose() }.await()
        }
    }
})

private suspend fun assertOverloaded(awaitRequest: suspend () -> Unit) {
    val error = runCatching { withTimeout(1_000) { awaitRequest() } }.exceptionOrNull()
    assertTrue(error is RejectedExecutionException, "Expected rejection, got $error")
}

private fun assertPendingRequestCanBeCancelled(
    method: String,
    awaitRequest: suspend (CircleCIAPIClient, () -> Unit) -> Unit,
) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val disposed = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val transport = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                cancelled.complete(Unit)
            }
        }).build()
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString(), transport)

        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            runBlocking {
                val request = launch(dispatcher) { awaitRequest(client) { disposed.complete(Unit) } }
                assertEquals(method, server.takeRequest(5, SECONDS)?.method)
                withTimeout(5_000) {
                    withContext(dispatcher) { assertTrue(request.isActive) }
                    request.cancelAndJoin()
                    disposed.await()
                    cancelled.await()
                }
            }
        }
    }
}
