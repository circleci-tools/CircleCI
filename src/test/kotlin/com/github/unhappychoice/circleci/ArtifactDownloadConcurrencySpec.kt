package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import io.reactivex.rxjava3.subjects.SingleSubject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.BufferedSink
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

object ArtifactDownloadConcurrencySpec : Spek({
    test("defaults to five minutes and allows a per-download extension") {
        artifactServer().use { origin ->
            repeat(2) { origin.enqueue(MockResponse(body = "ok")) }
            val timeouts = mutableListOf<Long>()
            val transport = artifactTransport().newBuilder()
                .addInterceptor { chain ->
                    timeouts.add(chain.call().timeout().timeoutNanos())
                    chain.proceed(chain.request())
                }
                .build()
            val cloud = CircleCIAPIClient("test-token", origin.url("/api/").toString(), transport)
            val server = CircleCIAPIClient.server("test-token", origin.url("/").toString(), false, transport)
            val artifact = artifactAt(origin, "/artifact")

            cloud.downloadArtifact(artifact) { it.reader().readText() }
                .test().awaitDone(5, SECONDS).assertResult("ok")
            server.downloadArtifact(artifact, Duration.ofMinutes(30)) { it.reader().readText() }
                .test().awaitDone(5, SECONDS).assertResult("ok")
            assertEquals(listOf(Duration.ofMinutes(5).toNanos(), Duration.ofMinutes(30).toNanos()), timeouts)
        }
    }

    test("preserves a configured transport call timeout for artifact downloads") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(body = "ok"))
            val timeout = Duration.ofMinutes(2)
            val transport = artifactTransport().newBuilder()
                .callTimeout(timeout)
                .addInterceptor { chain ->
                    assertEquals(timeout.toNanos(), chain.call().timeout().timeoutNanos())
                    chain.proceed(chain.request())
                }
                .build()
            val api = CircleCIAPIClient("test-token", origin.url("/api/").toString(), transport)

            api.downloadArtifact(artifactAt(origin, "/artifact")) { it.reader().readText() }
                .test().awaitDone(5, SECONDS).assertResult("ok")
        }
    }

    test("rejects transfer timeouts below one millisecond before sending a request") {
        artifactServer().use { origin ->
            val api = artifactClient(origin)
            val artifact = artifactAt(origin, "/artifact")

            listOf(Duration.ofMillis(-1), Duration.ZERO, Duration.ofNanos(999_999)).forEach { timeout ->
                api.downloadArtifact(artifact, timeout) { it.readBytes() }.test().awaitDone(5, SECONDS)
                    .assertError {
                        it is IllegalArgumentException && it.message == "Artifact transfer timeout must be at least 1 ms"
                    }
            }
            assertEquals(0, origin.requestCount)
        }
    }

    test("times out a progressing body and starts a queued download from another client") {
        artifactServer().use { origin ->
            val releaseHeld = CountDownLatch(1)
            val bodyStarted = CountDownLatch(1)
            origin.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.target) {
                    "/slow" -> MockResponse.Builder()
                        .body("x".repeat(1024))
                        .throttleBody(1, 50, MILLISECONDS)
                        .build()
                    "/queued" -> MockResponse(body = "next")
                    else -> MockResponse.Builder().body(pausedBody(releaseHeld)).build()
                }
            }
            val api = artifactClient(origin)
            val otherApi = artifactClient(origin)
            val held = List(ARTIFACT_DOWNLOAD_LIMIT - 1) { index ->
                api.downloadArtifact(artifactAt(origin, "/held-$index")) { it.readBytes() }.test()
            }
            try {
                repeat(held.size) { assertTrue(origin.takeRequest(5, SECONDS) != null) }
                val slow = api.downloadArtifact(artifactAt(origin, "/slow"), Duration.ofSeconds(3)) {
                    assertEquals('x'.code, it.read())
                    bodyStarted.countDown()
                    it.copyTo(OutputStream.nullOutputStream())
                }.test()
                try {
                    assertEquals("/slow", origin.takeRequest(5, SECONDS)?.target)
                    assertTrue(bodyStarted.await(5, SECONDS))
                    val queued = otherApi.downloadArtifact(artifactAt(origin, "/queued")) { it.reader().readText() }.test()
                    try {
                        assertNull(origin.takeRequest(200, MILLISECONDS))
                        slow.awaitDone(5, SECONDS).assertError {
                            it is InterruptedIOException && it.message == "timeout"
                        }
                        assertEquals("/queued", origin.takeRequest(5, SECONDS)?.target)
                        queued.awaitDone(5, SECONDS).assertResult("next")
                    } finally {
                        queued.dispose()
                    }
                } finally {
                    slow.dispose()
                }
            } finally {
                releaseHeld.countDown()
                held.forEach { it.dispose() }
            }
        }
    }

    test("completes a ninth download while eight success callbacks are blocked") {
        assertDownloadCompletesWhileCallbacksAreBlocked(200)
    }

    test("completes a ninth download while eight error callbacks are blocked") {
        assertDownloadCompletesWhileCallbacksAreBlocked(500)
    }

    test("consumes a nested download inline and delivers its result off the download worker") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(body = "outer"))
            origin.enqueue(MockResponse(body = "inner"))
            val api = artifactClient(origin)

            api.downloadArtifact(artifactAt(origin, "/outer")) {
                val worker = Thread.currentThread()
                api.downloadArtifact(artifactAt(origin, "/inner")) { inner ->
                    assertEquals(worker, Thread.currentThread())
                    inner.reader().readText()
                }.map { result ->
                    assertTrue(worker !== Thread.currentThread())
                    result
                }.timeout(5, SECONDS).blockingGet()
            }.test().awaitDone(10, SECONDS).assertResult("inner")
        }
    }

    test("rejects nested downloads when all workers are consuming artifacts") {
        artifactServer().use { origin ->
            repeat(ARTIFACT_DOWNLOAD_LIMIT) { origin.enqueue(MockResponse(body = "outer")) }
            val api = artifactClient(origin)
            val entered = CountDownLatch(ARTIFACT_DOWNLOAD_LIMIT)
            val rejected = CountDownLatch(ARTIFACT_DOWNLOAD_LIMIT)
            val cleanup = SingleSubject.create<Int>()
            val downloads = List(ARTIFACT_DOWNLOAD_LIMIT) {
                api.downloadArtifact(artifactAt(origin, "/outer")) { outer ->
                    entered.countDown()
                    assertTrue(entered.await(5, SECONDS))
                    val error = assertThrows(RejectedExecutionException::class.java) {
                        val inner = api.downloadArtifact(artifactAt(origin, "/inner")) { it.read() }
                        cleanup.ambWith(inner).blockingGet()
                    }
                    rejected.countDown()
                    assertTrue(rejected.await(5, SECONDS))
                    assertEquals(
                        "Nested artifact download cannot start: all $ARTIFACT_DOWNLOAD_LIMIT download slots are in use",
                        error.message,
                    )
                    outer.reader().readText()
                }.test()
            }

            try {
                downloads.forEach { it.awaitDone(10, SECONDS).assertResult("outer") }
                assertEquals(ARTIFACT_DOWNLOAD_LIMIT, origin.requestCount)
            } finally {
                cleanup.onSuccess(-1)
                downloads.forEach { it.dispose() }
            }
        }
    }

    test("keeps active downloads at the limit while bodies are paused, and releasing one starts the next queued download") {
        artifactServer().use { origin ->
            val heldTargets = (0 until ARTIFACT_DOWNLOAD_LIMIT).map { "/held-$it" }
            val resumeGates = heldTargets.associateWith { CountDownLatch(1) }
            origin.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val gate = resumeGates[request.target] ?: return MockResponse(body = "ok")
                    return MockResponse.Builder().body(pausedBody(gate)).build()
                }
            }
            val api = artifactClient(origin)
            val held = heldTargets.map { target ->
                api.downloadArtifact(artifactAt(origin, target)) { it.readBytes() }.test()
            }
            try {
                val seen = held.map { origin.takeRequest(5, SECONDS)?.target }.toSet()
                assertEquals(heldTargets.toSet(), seen)

                val queued = api.downloadArtifact(artifactAt(origin, "/queued")) { it.readBytes() }.test()
                try {
                    assertNull(origin.takeRequest(200, MILLISECONDS))

                    resumeGates.values.first().countDown()
                    held.first().awaitDone(5, SECONDS).assertComplete().assertNoErrors()

                    assertEquals("/queued", origin.takeRequest(5, SECONDS)?.target)
                    queued.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
                } finally {
                    queued.dispose()
                }
            } finally {
                resumeGates.values.forEach { it.countDown() }
                held.forEach { it.dispose() }
            }
        }
    }

    test("never sends a request for a download disposed while queued, and disposing an active download still cancels its network read") {
        artifactServer().use { origin ->
            val heldTargets = (0 until ARTIFACT_DOWNLOAD_LIMIT).map { "/held-$it" }
            val resumeGates = heldTargets.associateWith { CountDownLatch(1) }
            origin.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val gate = resumeGates[request.target] ?: return MockResponse(body = "ok")
                    return MockResponse.Builder().body(pausedBody(gate)).build()
                }
            }
            val api = artifactClient(origin)
            val cancelledRead = CountDownLatch(1)
            val activeToCancel = api.downloadArtifact(artifactAt(origin, heldTargets.first())) {
                assertEquals(PAUSED_BODY_FIRST[0].code, it.read())
                try {
                    it.copyTo(OutputStream.nullOutputStream())
                } catch (error: IOException) {
                    cancelledRead.countDown()
                    throw error
                }
            }.test()
            val otherHeld = heldTargets.drop(1).map { target ->
                api.downloadArtifact(artifactAt(origin, target)) { it.readBytes() }.test()
            }
            try {
                repeat(heldTargets.size) { origin.takeRequest(5, SECONDS) }

                val disposedQueued = api.downloadArtifact(artifactAt(origin, "/disposed-queued")) { it.readBytes() }.test()
                val queued = api.downloadArtifact(artifactAt(origin, "/queued")) { it.readBytes() }.test()
                try {
                    disposedQueued.dispose()
                    assertNull(origin.takeRequest(200, MILLISECONDS))

                    activeToCancel.dispose()
                    assertTrue(cancelledRead.await(5, SECONDS))

                    assertEquals("/queued", origin.takeRequest(5, SECONDS)?.target)
                    queued.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
                    assertNull(origin.takeRequest(200, MILLISECONDS))
                } finally {
                    disposedQueued.dispose()
                    queued.dispose()
                }
            } finally {
                resumeGates.values.forEach { it.countDown() }
                activeToCancel.dispose()
                otherHeld.forEach { it.dispose() }
            }
        }
    }
})

private fun assertDownloadCompletesWhileCallbacksAreBlocked(status: Int) {
    artifactServer().use { origin ->
        repeat(ARTIFACT_DOWNLOAD_LIMIT) { origin.enqueue(MockResponse(code = status, body = "held")) }
        origin.enqueue(MockResponse(body = "next"))
        val api = artifactClient(origin)
        val callbacksEntered = CountDownLatch(ARTIFACT_DOWNLOAD_LIMIT)
        val releaseCallbacks = CountDownLatch(1)
        val blockCallback = {
            callbacksEntered.countDown()
            releaseCallbacks.await()
        }
        val held = (0 until ARTIFACT_DOWNLOAD_LIMIT).map { index ->
            api.downloadArtifact(artifactAt(origin, "/held-$index")) { it.readBytes().decodeToString() }
                .subscribe(
                    { if (status == 200 && it == "held") blockCallback() },
                    { if (status == 500 && it is IOException) blockCallback() },
                )
        }
        try {
            assertTrue(callbacksEntered.await(5, SECONDS))
            repeat(ARTIFACT_DOWNLOAD_LIMIT) { origin.takeRequest(5, SECONDS) }

            val next = api.downloadArtifact(artifactAt(origin, "/next")) { it.readBytes().decodeToString() }.test()
            try {
                assertEquals("/next", origin.takeRequest(5, SECONDS)?.target)
                next.awaitDone(5, SECONDS).assertResult("next")
            } finally {
                next.dispose()
            }
        } finally {
            releaseCallbacks.countDown()
            held.forEach { it.dispose() }
        }
    }
}

private val concurrencyCertificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
private val concurrencyServerTls = HandshakeCertificates.Builder().heldCertificate(concurrencyCertificate).build()
private val concurrencyClientTls =
    HandshakeCertificates.Builder().addTrustedCertificate(concurrencyCertificate.certificate).build()

private fun artifactServer() = MockWebServer().apply {
    useHttps(concurrencyServerTls.sslSocketFactory())
    start()
}

private fun artifactClient(origin: MockWebServer): CircleCIAPIClient =
    CircleCIAPIClient("test-token", origin.url("/api/").toString(), artifactTransport())

private fun artifactTransport(): OkHttpClient = OkHttpClient.Builder()
    .sslSocketFactory(concurrencyClientTls.sslSocketFactory(), concurrencyClientTls.trustManager)
    .build()

private fun artifactAt(server: MockWebServer, path: String) = Artifact(server.url(path).toString(), "report", 0)

private const val PAUSED_BODY_FIRST = "first"
private const val PAUSED_BODY_REST = "-rest"

private fun pausedBody(resume: CountDownLatch): MockResponseBody = object : MockResponseBody {
    override val contentLength: Long = (PAUSED_BODY_FIRST.length + PAUSED_BODY_REST.length).toLong()

    override fun writeTo(sink: BufferedSink) {
        sink.writeUtf8(PAUSED_BODY_FIRST)
        sink.flush()
        resume.await()
        sink.writeUtf8(PAUSED_BODY_REST)
    }
}
