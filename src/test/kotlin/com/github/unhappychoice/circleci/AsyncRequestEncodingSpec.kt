package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.TriggerNewBuildRequest
import com.github.unhappychoice.circleci.v1.response.Build
import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import com.github.unhappychoice.circleci.v2.response.MessageResponse
import com.google.gson.JsonParser
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.observers.TestObserver
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.Headers.Companion.headersOf
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.BufferedSink
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertThrowsExactly
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek

object AsyncRequestEncodingSpec : Spek({
    listOf("v1", "v1.1").forEach { version ->
        test("$version encodes only admitted JSON bodies and replays them on same-origin redirects") {
            withSerialIo { io ->
                val releaseSlot = CountDownLatch(1)
                val dispatcher = okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 }
                val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
                val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
                val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
                val transport = OkHttpClient.Builder()
                    .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                    .dispatcher(dispatcher)
                    .build()
                val projectPath = if (version == "v1") "project/org/repo" else "project/github/org/repo"
                val triggerPath = "/api/$version/$projectPath"
                MockWebServer().use { server ->
                    server.useHttps(serverTls.sslSocketFactory())
                    server.dispatcher = object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                            "/api/v2/pipeline/held/workflow" -> {
                                releaseSlot.await(10, SECONDS)
                                MockResponse(body = """{"items":[],"next_page_token":null}""")
                            }
                            triggerPath -> MockResponse(code = 307, headers = headersOf("Location", "/redirected"))
                            "/redirected" -> MockResponse(body = """{"build_num":42}""")
                            else -> MockResponse(code = 404)
                        }
                    }
                    server.start()
                    val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)
                    val held = api.clientV2().getPipelineWorkflows("held").test()
                    val canceledCall = TestObserver<Build>()
                    val admittedCall = TestObserver<Build>()
                    try {
                        assertEquals("/api/v2/pipeline/held/workflow", server.takeRequest(5, SECONDS)?.url?.encodedPath)
                        val canceled = PausedEncoding().apply { release() }
                        val admitted = PausedEncoding().apply { release() }
                        triggerLegacyBuild(api, version, canceled.parameters).subscribe(canceledCall)
                        triggerLegacyBuild(api, version, admitted.parameters).subscribe(admittedCall)
                        awaitIo(io)
                        assertFalse(canceled.hasStarted)
                        assertFalse(admitted.hasStarted)
                        canceledCall.dispose()
                        awaitIo(io)

                        releaseSlot.countDown()
                        admitted.awaitStart()
                        admittedCall.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
                            .assertValue { it.buildNum == 42 }
                        val body = assertLegacyBuildRequest(server, triggerPath)
                        assertEquals(body, assertLegacyBuildRequest(server, "/redirected"))
                        assertFalse(canceled.hasStarted)
                        canceledCall.assertEmpty()
                        assertEquals(3, server.requestCount)
                    } finally {
                        canceledCall.dispose()
                        admittedCall.dispose()
                        releaseSlot.countDown()
                        held.dispose()
                    }
                }
            }
        }

        test("$version delivers JSON encoding failures without sending a request") {
            val failure = IllegalStateException("Cannot read build parameters")
            val parameters = object : Map<String, Any> by mapOf("deploy" to true) {
                override val entries: Set<Map.Entry<String, Any>> get() = throw failure
            }
            MockWebServer().use { server ->
                server.start()
                val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString())

                triggerLegacyBuild(api, version, parameters).test().awaitDone(5, SECONDS)
                    .assertError { it is IOException && it.message == "Failed to encode JSON request body" && it.cause === failure }
                    .assertNoValues()
                    .assertNotComplete()
                assertEquals(0, server.requestCount)
            }
        }
    }

    test("the async V2 transport skips encoding an already canceled call") {
        val body = object : RequestBody() {
            override fun contentType() = "application/json".toMediaType()

            override fun writeTo(sink: BufferedSink) {
                throw AssertionError("A canceled call must not write its request body")
            }
        }
        MockWebServer().use { server ->
            server.start()
            val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString())
            val request = Request.Builder().url(server.url("/api/v2/pipeline/continue")).post(body).build()
            val call = api.okHttpV2.newCall(request)
            call.cancel()

            val error = assertThrows(IOException::class.java) { call.execute().close() }
            assertEquals("Canceled", error.message)
            assertEquals(0, server.requestCount)
        }
    }

    // With the queue's tag, encoding can finish between call.cancel() and pendingLookup.dispose().
    listOf("direct" to null, "tagged" to SerialDisposable()).forEach { (kind, pendingLookup) ->
        test("the async V2 transport stops before the next interceptor when encoding cancels a $kind call") {
            lateinit var call: Call
            val body = object : RequestBody() {
                override fun contentType() = "application/json".toMediaType()

                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("{}")
                    call.cancel()
                }
            }
            val transport = OkHttpClient.Builder()
                .addInterceptor { error("A canceled call must not proceed after encoding") }
                .build()
            MockWebServer().use { server ->
                server.start()
                val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)
                val request = Request.Builder().url(server.url("/api/v2/pipeline/continue"))
                    .tag(SerialDisposable::class.java, pendingLookup)
                    .post(body)
                    .build()
                call = api.okHttpV2.newCall(request)

                val error = if (pendingLookup == null) {
                    assertThrows(IOException::class.java) { call.execute().close() }
                } else {
                    assertThrowsExactly(IOException::class.java) { call.execute().close() }
                }
                assertEquals("Canceled", error.message)
                assertEquals(0, server.requestCount)
            }
        }
    }

    test("V2 preserves synchronous encoding failures and wraps asynchronous failures in IOException") {
        val failure = IllegalStateException("Cannot read pipeline parameters")
        val parameters = object : Map<String, Any> by mapOf("deploy" to true) {
            override val entries: Set<Map.Entry<String, Any>> get() = throw failure
        }
        val request = ContinuePipelineRequest("test-key", "version: 2.1", parameters)
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/api/").toString()
            CircleCIAPIClient("test-token", url).clientV2().continuePipeline(request).test()
                .assertError(failure).assertNoValues().assertNotComplete()

            CircleCIAPIClient.async("test-token", url).clientV2().continuePipeline(request).test().awaitDone(5, SECONDS)
                .assertError { it is IOException && it.message == "Failed to encode JSON request body" && it.cause === failure }
                .assertNoValues()
                .assertNotComplete()
            assertEquals(0, server.requestCount)
        }
    }

    test("V2 bodies encode only after admission and queued cancellation skips encoding") {
        withSerialIo { io ->
            val releaseSlot = CountDownLatch(1)
            val dispatcher = okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 }
            val transport = OkHttpClient.Builder().dispatcher(dispatcher).build()
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.url.encodedPath.endsWith("/workflow")) {
                            releaseSlot.await(10, SECONDS)
                            return MockResponse(body = """{"items":[],"next_page_token":null}""")
                        }
                        return MockResponse(body = """{"message":"Pipeline continued"}""")
                    }
                }
                server.start()
                val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV2()
                val held = client.getPipelineWorkflows("held").test()
                try {
                    assertEquals("/api/v2/pipeline/held/workflow", server.takeRequest(5, SECONDS)?.url?.encodedPath)
                    val canceled = PausedEncoding().apply { release() }
                    val admitted = PausedEncoding().apply { release() }
                    val canceledCall = client.continuePipeline(canceled.request).test()
                    val admittedCall = client.continuePipeline(admitted.request).test()
                    try {
                        awaitIo(io)
                        assertFalse(canceled.hasStarted)
                        assertFalse(admitted.hasStarted)
                        canceledCall.dispose()
                        awaitIo(io)

                        releaseSlot.countDown()
                        admitted.awaitStart()
                        admittedCall.awaitDone(5, SECONDS).assertResult(MessageResponse("Pipeline continued"))
                        assertContinuationRequest(server)
                        assertFalse(canceled.hasStarted)
                        canceledCall.assertEmpty()
                        assertEquals(2, server.requestCount)
                    } finally {
                        admittedCall.dispose()
                        canceledCall.dispose()
                    }
                } finally {
                    releaseSlot.countDown()
                    held.dispose()
                }
            }
        }
    }

    test("a stalled JSON encoder times out and releases the host slot before encoding resumes") {
        val transport = OkHttpClient.Builder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 })
            .callTimeout(500, MILLISECONDS)
            .build()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"message":"Pipeline continued"}"""))
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV2()
            val encoding = PausedEncoding()
            val subscriber = client.continuePipeline(encoding.request).test()
            try {
                encoding.awaitStart()
                val next = client.continuePipeline(PausedEncoding().apply { release() }.request).test()
                assertTrue(subscriber.await(3, SECONDS))
                subscriber.assertFailure(InterruptedIOException::class.java)
                next.awaitDone(5, SECONDS).assertResult(MessageResponse("Pipeline continued"))
                assertContinuationRequest(server)
            } finally {
                encoding.release()
            }
            encoding.awaitResume()
            assertNull(server.takeRequest(250, MILLISECONDS))
            subscriber.assertFailure(InterruptedIOException::class.java)
        }
    }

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

    listOf(true, false).forEach { cancel ->
        val reason = if (cancel) "cancellation" else "timeout"
        test("synchronous $reason frees all await workers while JSON encoding remains paused") {
            val transport = OkHttpClient.Builder().apply {
                if (!cancel) callTimeout(500, MILLISECONDS)
            }.build()
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """{"id":"user-id","login":"octocat","name":"The Octocat"}"""))
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString(), transport).clientV2()
                val encodings = List(8) { PausedEncoding() }
                runBlocking {
                    val calls = encodings.map { encoding ->
                        async(start = CoroutineStart.UNDISPATCHED) {
                            runCatching { client.continuePipeline(encoding.request).await() }
                        }
                    }
                    try {
                        encodings.forEach { it.awaitStart() }
                        val login = withTimeoutOrNull(5_000) {
                            if (cancel) {
                                calls.forEach { it.cancel() }
                                calls.forEach { it.join() }
                                assertTrue(calls.all { it.isCancelled })
                            } else {
                                calls.forEach { assertTrue(it.await().exceptionOrNull() is InterruptedIOException) }
                            }
                            client.getMe().await().login
                        }
                        assertEquals("octocat", login)
                        assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
                    } finally {
                        encodings.forEach { it.release() }
                    }
                }
                encodings.forEach { it.awaitResume() }
                assertNull(server.takeRequest(250, MILLISECONDS))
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
    private val resumed = CountDownLatch(1)
    val parameters: Map<String, Any> = object : Map<String, Any> by mapOf("deploy" to true) {
        override val entries: Set<Map.Entry<String, Any>>
            get() {
                started.countDown()
                released.join()
                resumed.countDown()
                return mapOf("deploy" to true).entries
            }
    }
    val request = ContinuePipelineRequest("test-key", "version: 2.1", parameters)

    val hasStarted: Boolean get() = started.count == 0L

    fun awaitStart() = assertTrue(started.await(5, SECONDS), "Gson should start encoding the parameters")

    fun awaitResume() = assertTrue(resumed.await(5, SECONDS), "Gson should resume encoding the parameters")

    fun release() {
        released.complete(Unit)
    }
}

@Suppress("DEPRECATION")
private fun triggerLegacyBuild(api: CircleCIAPIClient, version: String, parameters: Map<String, Any>): Observable<Build> {
    val request = TriggerNewBuildRequest(tag = "rélease", buildParameters = parameters)
    return if (version == "v1") api.client().triggerNewBuild("org", "repo", request)
    else api.client1_1().triggerNewBuild("github", "org", "repo", request)
}

private fun assertLegacyBuildRequest(server: MockWebServer, path: String): String {
    val request = requireNotNull(server.takeRequest(5, SECONDS))
    val body = requireNotNull(request.body)
    assertEquals(path, request.url.encodedPath)
    assertEquals("POST", request.method)
    assertEquals(body.size.toString(), request.headers["Content-Length"])
    val json = body.utf8()
    val expected = """{"tag":"rélease","build_parameters":{"deploy":true}}"""
    assertEquals(JsonParser.parseString(expected), JsonParser.parseString(json))
    return json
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

            assertContinuationRequest(server)
        } finally {
            encoding.release()
        }
    }
}

private fun assertContinuationRequest(server: MockWebServer) {
    val received = requireNotNull(server.takeRequest(5, SECONDS))
    val expected = """{"continuation-key":"test-key","configuration":"version: 2.1","parameters":{"deploy":true}}"""
    assertEquals("/api/v2/pipeline/continue", received.url.encodedPath)
    assertEquals(JsonParser.parseString(expected), JsonParser.parseString(received.body?.utf8()))
}
