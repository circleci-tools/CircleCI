package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import io.reactivex.rxjava3.subjects.SingleSubject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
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
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration.Companion.seconds

object ArtifactDownloadConcurrencySpec : Spek({
    test("an async run poll completes while five same-host downloads wait for headers") {
        artifactServer().use { origin ->
            val releaseDownloads = CountDownLatch(1)
            val runPath = "/api/v3/runs/active"
            origin.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target == runPath) {
                        return MockResponse(body = """{"data":{"id":"active","attributes":{"phase":"ended"}}}""")
                    }
                    releaseDownloads.await()
                    return MockResponse(body = "artifact")
                }
            }
            val api = CircleCIAPIClient.async(
                "test-token", origin.url("/api/").toString(), artifactTransport(),
                privateArtifactOrigins = setOf(origin.url("/").toString()),
            )
            val paths = List(5) { "/held-$it" }
            val downloads = paths.map { path ->
                api.downloadArtifact(artifactAt(origin, path)) { it.reader().readText() }.test()
            }
            try {
                try {
                    assertEquals(paths.toSet(), paths.map { origin.takeRequest(5, SECONDS)?.target }.toSet())
                    api.clientV3().waitForRun("active", 1.seconds, 2.seconds).test()
                        .awaitDone(5, SECONDS).assertComplete().assertNoErrors().assertValue { it.data.id == "active" }
                    assertEquals(runPath, origin.takeRequest(5, SECONDS)?.target)
                    downloads.forEach { it.assertEmpty() }
                } finally {
                    releaseDownloads.countDown()
                }
                downloads.forEach { it.awaitDone(5, SECONDS).assertResult("artifact") }
            } finally {
                downloads.forEach { it.dispose() }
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

    test("skips a nested download disposed at subscription") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(body = "outer"))
            val api = artifactClient(origin)

            api.downloadArtifact(artifactAt(origin, "/outer")) { outer ->
                api.downloadArtifact<String>(artifactAt(origin, "/disposed-inner")) {
                    error("A disposed download must not consume an artifact")
                }.test(true).assertEmpty()
                outer.reader().readText()
            }.test().awaitDone(10, SECONDS).assertResult("outer")

            assertEquals(1, origin.requestCount)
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

    test("bounds pending downloads while all active response bodies are paused") {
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

                val queuedTargets = List(ARTIFACT_DOWNLOAD_PENDING_LIMIT) { "/queued-$it" }
                val queued = queuedTargets.map { target ->
                    api.downloadArtifact(artifactAt(origin, target)) { it.reader().readText() }.test()
                }
                try {
                    val entered = CountDownLatch(REJECTION_WORKERS)
                    val overflow = api.downloadArtifact(artifactAt(origin, "/retry")) { it.readBytes() }
                    val retries = List(REJECTION_WORKERS) {
                        overflow.doOnError {
                            entered.countDown()
                            assertTrue(entered.await(5, SECONDS))
                            assertThrows(RejectedExecutionException::class.java) {
                                overflow.timeout(5, SECONDS).blockingGet()
                            }
                        }.test()
                    }
                    retries.forEach { it.awaitDone(10, SECONDS).assertFailure(RejectedExecutionException::class.java) }

                    assertBoundedRejections(polling = false) {
                        api.downloadArtifact(artifactAt(origin, "/burst-$it")) { it.readBytes() }
                    }
                    api.downloadArtifact(artifactAt(origin, "/overflow")) { it.readBytes() }.test()
                        .awaitDone(5, SECONDS).assertError(RejectedExecutionException::class.java)

                    queued.first().dispose()
                    val replacement = api.downloadArtifact(artifactAt(origin, "/replacement")) {
                        it.reader().readText()
                    }.test()
                    try {
                        api.downloadArtifact(artifactAt(origin, "/overflow-again")) { it.readBytes() }.test()
                            .awaitDone(5, SECONDS).assertError(RejectedExecutionException::class.java)
                        replacement.assertEmpty()
                        assertNull(origin.takeRequest(200, MILLISECONDS))

                        resumeGates.getValue(heldTargets.first()).countDown()
                        held.first().awaitDone(5, SECONDS).assertComplete().assertNoErrors()

                        assertEquals(queuedTargets[1], origin.takeRequest(5, SECONDS)?.target)
                        queued.drop(1).forEach { it.awaitDone(5, SECONDS).assertResult("ok") }
                        replacement.awaitDone(5, SECONDS).assertResult("ok")
                        (queuedTargets.drop(2) + "/replacement").forEach { target ->
                            assertEquals(target, origin.takeRequest(5, SECONDS)?.target)
                        }
                        assertEquals(ARTIFACT_DOWNLOAD_LIMIT + ARTIFACT_DOWNLOAD_PENDING_LIMIT, origin.requestCount)
                    } finally {
                        replacement.dispose()
                    }
                } finally {
                    queued.forEach { it.dispose() }
                }
            } finally {
                resumeGates.values.forEach { it.countDown() }
                held.forEach { it.awaitDone(5, SECONDS).dispose() }
            }
        }
    }

    test("downloads an artifact with a timeout that truncates to the maximum supported milliseconds") {
        artifactServer().use { origin ->
            val timeout = Duration.ofMillis(Int.MAX_VALUE.toLong()).plusNanos(999_999)
            origin.enqueue(MockResponse(body = "artifact data"))

            artifactClient(origin, timeout).downloadArtifact(artifactAt(origin, "/artifact")) {
                it.readBytes().decodeToString()
            }.test().awaitDone(5, SECONDS).assertResult("artifact data")
        }
    }

    test("releases download slots when initial DNS lookups exceed the deadline") {
        assertQueuedDownloadCompletesWithBlockedDns(redirect = false)
    }

    test("releases download slots when redirect DNS lookups exceed the deadline") {
        assertQueuedDownloadCompletesWithBlockedDns(redirect = true)
    }

    test("releases download slots when initial DNS lookups are disposed") {
        assertQueuedDownloadCompletesWithBlockedDns(redirect = false, dispose = true)
    }

    test("releases download slots when redirect DNS lookups are disposed") {
        assertQueuedDownloadCompletesWithBlockedDns(redirect = true, dispose = true)
    }

    test("cancels a steadily streaming body at the call timeout and starts a queued download") {
        assertQueuedDownloadStartsAfterTimeout()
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

private fun assertQueuedDownloadCompletesWithBlockedDns(redirect: Boolean, dispose: Boolean = false) {
    artifactServer().use { origin ->
        val blockedHost = "blocked.example"
        val blockedUrl = origin.url("/blocked").newBuilder().host(blockedHost).build()
        val entered = CountDownLatch(ARTIFACT_DOWNLOAD_LIMIT)
        val release = CompletableFuture<Unit>()
        val exited = CountDownLatch(ARTIFACT_DOWNLOAD_LIMIT)
        val transport = artifactTransport().newBuilder().dns { hostname ->
            if (hostname == blockedHost) {
                entered.countDown()
                release.join()
                exited.countDown()
                throw UnknownHostException(hostname)
            }
            Dns.SYSTEM.lookup(hostname)
        }.build()
        val dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.target == "/redirect") {
                    MockResponse.Builder().code(302).addHeader("Location", blockedUrl.toString()).build()
                } else {
                    MockResponse(body = "next")
                }
        }
        origin.dispatcher = dispatcher
        val baseUrl = origin.url("/api/").toString()
        val allowed = setOf(origin.url("/").toString())
        val timeout = if (dispose) Duration.ofMinutes(5) else Duration.ofSeconds(2)
        val api = CircleCIAPIClient("test-token", baseUrl, transport, timeout, privateArtifactOrigins = allowed)
        val artifact = if (redirect) artifactAt(origin, "/redirect") else Artifact(blockedUrl.toString(), "report", 0)
        val blocked = List(ARTIFACT_DOWNLOAD_LIMIT) { api.downloadArtifact(artifact) { it.read() }.test() }
        try {
            assertTrue(entered.await(5, SECONDS))
            blocked.forEach { it.assertEmpty() }
            val nextApi = CircleCIAPIClient("test-token", baseUrl, transport, privateArtifactOrigins = allowed)
            val queued = nextApi.downloadArtifact(artifactAt(origin, "/next")) { it.reader().readText() }.test()
            try {
                if (dispose) {
                    blocked.forEach { it.dispose() }
                } else {
                    blocked.forEach { it.awaitDone(5, SECONDS).assertError(InterruptedIOException::class.java) }
                }
                queued.awaitDone(5, SECONDS).assertResult("next")
                assertEquals(ARTIFACT_DOWNLOAD_LIMIT.toLong(), exited.count)
                if (dispose) blocked.forEach { it.assertEmpty() }
            } finally {
                queued.dispose()
            }
        } finally {
            release.complete(Unit)
            blocked.forEach { it.dispose() }
            if (entered.count == 0L) assertTrue(exited.await(5, SECONDS))
        }
    }
}

private fun assertQueuedDownloadStartsAfterTimeout() {
    artifactServer().use { origin ->
        val resume = CountDownLatch(1)
        val slowBodyStarted = CountDownLatch(1)
        origin.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.target) {
                "/held" -> MockResponse.Builder().body(pausedBody(resume)).build()
                "/slow" -> MockResponse.Builder().body("x".repeat(8192 * 100))
                    .throttleBody(8192, 100, MILLISECONDS).build()
                else -> MockResponse(body = "next")
            }
        }
        val api = artifactClient(origin)
        val held = List(ARTIFACT_DOWNLOAD_LIMIT - 1) {
            api.downloadArtifact(artifactAt(origin, "/held")) { it.readBytes() }.test()
        }
        try {
            repeat(held.size) { assertEquals("/held", origin.takeRequest(5, SECONDS)?.target) }
            val slow = artifactClient(origin, Duration.ofSeconds(3))
                .downloadArtifact(artifactAt(origin, "/slow")) {
                    assertEquals('x'.code, it.read())
                    slowBodyStarted.countDown()
                    it.copyTo(OutputStream.nullOutputStream())
                }.test()
            try {
                assertEquals("/slow", origin.takeRequest(5, SECONDS)?.target)
                assertTrue(slowBodyStarted.await(5, SECONDS))
                val queued = api.downloadArtifact(artifactAt(origin, "/queued")) { it.reader().readText() }.test()
                try {
                    assertNull(origin.takeRequest(200, MILLISECONDS))
                    slow.awaitDone(5, SECONDS).assertError(InterruptedIOException::class.java)
                    assertEquals("/queued", origin.takeRequest(5, SECONDS)?.target)
                    queued.awaitDone(5, SECONDS).assertResult("next")
                } finally {
                    queued.dispose()
                }
            } finally {
                slow.dispose()
            }
        } finally {
            resume.countDown()
            held.forEach { it.awaitDone(5, SECONDS).dispose() }
        }
    }
}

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

private fun artifactClient(origin: MockWebServer, timeout: Duration? = null): CircleCIAPIClient {
    val transport = artifactTransport()
    val baseUrl = origin.url("/api/").toString()
    val origins = setOf(origin.url("/").toString())
    return if (timeout == null) CircleCIAPIClient("test-token", baseUrl, transport, privateArtifactOrigins = origins)
    else CircleCIAPIClient("test-token", baseUrl, transport, timeout, privateArtifactOrigins = origins)
}

private fun artifactTransport() = OkHttpClient.Builder()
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
