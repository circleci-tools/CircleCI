package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import com.github.unhappychoice.circleci.v2.response.MessageResponse
import com.google.gson.JsonParser
import io.reactivex.rxjava3.observers.TestObserver
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek

object AsyncRequestEncodingSpec : Spek({
    test("subscribe returns while V2 request body encoding is paused") {
        withPausedEncoding { client, encoding ->
            val executor = Executors.newSingleThreadExecutor()
            val subscriber = TestObserver<MessageResponse>()
            try {
                val subscription = executor.submit { client.continuePipeline(encoding.request).subscribe(subscriber) }
                encoding.awaitStart()
                subscription.get(5, SECONDS)
                subscriber.assertEmpty()

                encoding.release()
                assertTrue(subscriber.await(5, SECONDS))
                subscriber.assertResult(MessageResponse("Pipeline continued"))
            } finally {
                subscriber.dispose()
                executor.shutdownNow()
            }
        }
    }

    test("await yields a single-threaded dispatcher while V2 request body encoding is paused") {
        withPausedEncoding { client, encoding ->
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                runBlocking {
                    val response = async(dispatcher) { client.continuePipeline(encoding.request).await() }
                    try {
                        encoding.awaitStart()
                        val probe = async(dispatcher) { assertTrue(response.isActive) }
                        withTimeout(5_000) { probe.await() }
                    } finally {
                        encoding.release()
                    }
                    assertEquals(MessageResponse("Pipeline continued"), withTimeout(5_000) { response.await() })
                }
            }
        }
    }

    test("disposing an async subscription returns while request body encoding is paused") {
        withPausedEncoding(expectRequest = false) { client, encoding ->
            val subscriber = client.continuePipeline(encoding.request).test()
            val executor = Executors.newSingleThreadExecutor()
            try {
                encoding.awaitStart()
                executor.submit { subscriber.dispose() }.get(5, SECONDS)
                assertTrue(subscriber.isDisposed)
                subscriber.assertEmpty()
            } finally {
                encoding.release()
                subscriber.dispose()
                executor.shutdownNow()
            }
        }
    }

    listOf(true, false).forEach { asyncClient ->
        val clientMode = if (asyncClient) "asynchronous" else "synchronous"
        test("cancelling $clientMode await returns while request body encoding is paused") {
            withPausedEncoding(expectRequest = false, asyncClient = asyncClient) { client, encoding ->
                val executor = Executors.newSingleThreadExecutor()
                try {
                    runBlocking {
                        val response = async(start = CoroutineStart.UNDISPATCHED) {
                            client.continuePipeline(encoding.request).await()
                        }
                        try {
                            encoding.awaitStart()
                            executor.submit { response.cancel() }.get(5, SECONDS)
                            withTimeout(5_000) { response.join() }
                            assertTrue(response.isCancelled)
                        } finally {
                            encoding.release()
                        }
                    }
                } finally {
                    executor.shutdownNow()
                }
            }
        }
    }
})

private class PausedEncoding {
    private val started = CountDownLatch(1)
    private val released = CompletableFuture<Unit>()
    private val parameters = object : Map<String, Any> by mapOf("deploy" to true) {
        override val entries: Set<Map.Entry<String, Any>>
            get() {
                started.countDown()
                released.join()
                return mapOf("deploy" to true).entries
            }
    }
    val request = ContinuePipelineRequest("test-key", "version: 2.1", parameters)

    fun awaitStart() = assertTrue(started.await(5, SECONDS), "Gson should start encoding the parameters")

    fun release() {
        released.complete(Unit)
    }
}

private fun withPausedEncoding(
    expectRequest: Boolean = true,
    asyncClient: Boolean = true,
    block: (CircleCIAPIClientV2, PausedEncoding) -> Unit,
) {
    val encoding = PausedEncoding()
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = """{"message":"Pipeline continued"}"""))
        val baseUrl = server.url("/api/").toString()
        val client = if (asyncClient) {
            CircleCIAPIClient.async("test-token", baseUrl)
        } else {
            CircleCIAPIClient("test-token", baseUrl)
        }
        try {
            block(client.clientV2(), encoding)
            if (!expectRequest) return

            val received = requireNotNull(server.takeRequest(5, SECONDS))
            val expected = """{"continuation-key":"test-key","configuration":"version: 2.1","parameters":{"deploy":true}}"""
            assertEquals("/api/v2/pipeline/continue", received.url.encodedPath)
            assertEquals(JsonParser.parseString(expected), JsonParser.parseString(received.body?.utf8()))
        } finally {
            encoding.release()
        }
    }
}
