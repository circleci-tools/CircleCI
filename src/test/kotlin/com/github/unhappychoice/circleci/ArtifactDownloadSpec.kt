package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import io.reactivex.rxjava3.observers.TestObserver
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.jupiter.api.Assertions.*
import org.spekframework.spek2.Spek
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLHandshakeException

object ArtifactDownloadSpec : Spek({
    test("public clients permit the configured private HTTPS origin and still block other ports") {
        artifactServer(InetAddress.getByName("127.0.0.1")).use { allowed ->
            artifactServer(InetAddress.getByName("127.0.0.1")).use { blocked ->
                val allowedUrl = allowed.url("/artifact").newBuilder().host("127.0.0.1").build()
                val blockedUrl = allowedUrl.newBuilder().port(blocked.port).build()
                val origins = setOf(allowedUrl.newBuilder().encodedPath("/").build().toString())
                val instanceUrl = "https://ci.example"
                val clients = listOf<CircleCIServerClient>(
                    CircleCIServerClientImpl(CircleCIAPIClient("test-token", origins)),
                    CircleCIServerClientImpl(CircleCIAPIClient.async("test-token", origins)),
                    CircleCIAPIClient.server("test-token", instanceUrl, origins),
                    CircleCIAPIClient.serverAsync("test-token", instanceUrl, origins),
                )
                clients.forEach { client ->
                    client.downloadArtifact(Artifact(blockedUrl.toString(), "report", 0)) { it.read() }.test().awaitDone(5, SECONDS)
                        .assertNoValues().assertError(UnknownHostException::class.java)
                    // Reaching TLS with the untrusted mock certificate proves the destination passed the IP check.
                    client.downloadArtifact(Artifact(allowedUrl.toString(), "report", 0)) { it.read() }.test().awaitDone(5, SECONDS)
                        .assertNoValues().assertError(SSLHandshakeException::class.java)
                }
            }
        }
    }

    test("public clients reject malformed private HTTPS origins") {
        val timeout = Duration.ofSeconds(1)
        val instanceUrl = "https://ci.example"
        listOf("https://bad host", "http://storage.example", "https://storage.example/path").forEach { origin ->
            val origins = setOf(origin)
            listOf(
                { CircleCIAPIClient("test-token", origins, timeout) },
                { CircleCIAPIClient.async("test-token", origins, timeout) },
                { CircleCIAPIClient.server("test-token", instanceUrl, origins, timeout) },
                { CircleCIAPIClient.serverAsync("test-token", instanceUrl, origins, timeout) },
            ).forEach { createClient ->
                val error = assertThrows(IllegalArgumentException::class.java) {
                    val _ = createClient()
                }
                assertEquals("Private artifact destination must be an HTTPS origin", error.message)
            }
        }
    }

    test("streams a listed binary artifact through relative and cross-origin redirects") {
        artifactServer().use { origin ->
            artifactServer().use { storage ->
                val bytes = byteArrayOf(0, 1, -1, 10)
                val url = origin.url("/reports/artifact")
                origin.enqueue(MockResponse(body = """{"items":[{"url":"$url","path":"report","node_index":0}]}"""))
                origin.enqueue(redirect("next", 307))
                origin.enqueue(redirect(storage.url("/blob?signature=abc").toString()))
                storage.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())

                val api = artifactClient(origin, storage = storage)
                val artifact = api.clientV2().getJobArtifacts("gh/org/repo", "123").blockingSingle().items.single()
                val download = api.downloadArtifact(artifact) { it.readBytes() }
                assertEquals(1, origin.requestCount)
                assertArrayEquals(bytes, download.blockingGet())

                assertEquals("test-token", origin.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
                listOf("/reports/artifact", "/reports/next").forEach { path ->
                    val received = origin.takeRequest(5, SECONDS)!!
                    assertEquals(path, received.target)
                    assertEquals("GET", received.method)
                    assertEquals("test-token", received.headers["Circle-Token"])
                }
                val received = storage.takeRequest(5, SECONDS)!!
                assertEquals("/blob?signature=abc", received.target)
                assertEquals("GET", received.method)
                assertNull(received.headers["Circle-Token"])
                assertNull(received.headers["Authorization"])
            }
        }
    }

    test("an unauthenticated download stays unauthenticated when redirected to the API origin") {
        artifactServer().use { origin ->
            artifactServer().use { storage ->
                storage.enqueue(redirect(origin.url("/artifact").toString()))
                origin.enqueue(MockResponse(body = "data"))

                assertEquals("data", artifactClient(origin, storage = storage).downloadArtifact(artifactAt(storage)) {
                    it.reader().readText()
                }.blockingGet())

                assertNull(storage.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
                assertNull(origin.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
            }
        }
    }

    test("rejects unapproved initial destinations and redirects before connecting") {
        artifactServer().use { origin ->
            artifactServer().use { target ->
                val connects = AtomicInteger()
                val transport = artifactTransport().eventListener(object : EventListener() {
                    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                        connects.incrementAndGet()
                    }
                }).dns { hostname ->
                    if (hostname == "private-storage.example") {
                        listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("10.1.2.3"))
                    } else {
                        listOf(InetAddress.getLoopbackAddress())
                    }
                }.build()
                val cloud = CircleCIAPIClient("test-token", "https://circleci.com/api/", transport)
                val server = CircleCIAPIClient.server("test-token", origin.url("/").toString(), false, transport)
                val destinations = listOf(
                    artifactAt(target),
                    Artifact(target.url("/artifact").newBuilder().host("127.0.0.1").build().toString(), "report", 0),
                    Artifact("https://[::ffff:127.0.0.1]/artifact", "report", 0),
                    Artifact("https://private-storage.example/artifact", "report", 0),
                )

                destinations.forEach { artifact ->
                    cloud.downloadArtifact(artifact) { it.read() }.test().awaitDone(5, SECONDS)
                        .assertNoValues().assertError(UnknownHostException::class.java)
                }
                assertEquals(0, connects.get())

                destinations.forEach { artifact ->
                    origin.enqueue(redirect(artifact.url))
                    server.downloadArtifact(artifactAt(origin)) { it.read() }.test().awaitDone(5, SECONDS)
                        .assertNoValues().assertError(UnknownHostException::class.java)
                }
                assertEquals(1, connects.get())
                assertEquals(destinations.size, origin.requestCount)
                assertEquals(0, target.requestCount)
            }
        }
    }

    test("follows a public HTTPS storage redirect using the validated DNS answer") {
        artifactServer().use { origin ->
            artifactServer().use { storage ->
                val lookups = AtomicInteger()
                val publicAddress = InetAddress.getByName("8.8.8.8")
                val transport = artifactTransport().dns {
                    if (it == "public-storage.example") {
                        assertEquals(1, lookups.incrementAndGet())
                        listOf(publicAddress)
                    } else {
                        listOf(InetAddress.getLoopbackAddress())
                    }
                }.socketFactory(storageSocketFactory(publicAddress, storage.port)).build()
                val url = storage.url("/blob").newBuilder().host("public-storage.example").build()
                origin.enqueue(redirect(url.toString()))
                storage.enqueue(MockResponse(body = "blob"))
                val api = CircleCIAPIClient.server("test-token", origin.url("/").toString(), false, transport)

                assertEquals("blob", api.downloadArtifact(artifactAt(origin)) { it.reader().readText() }.blockingGet())
                assertEquals("test-token", origin.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
                assertNull(storage.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
                assertEquals(1, lookups.get())
            }
        }
    }

    test("allows a consumer to wait for a same-host download with one dispatcher slot") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(body = "outer"))
            origin.enqueue(MockResponse(body = "inner"))
            val api = artifactClient(origin, Dispatcher().apply { maxRequestsPerHost = 1 })
            val artifact = artifactAt(origin)

            api.downloadArtifact(artifact) { outer ->
                val inner = api.downloadArtifact(artifact) { it.reader().readText() }
                    .timeout(5, SECONDS).blockingGet()
                outer.reader().readText() to inner
            }.test().awaitDone(10, SECONDS).assertResult("outer" to "inner")
        }
    }

    test("closes the stream after the consumer returns or throws") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(body = "data"))
            origin.enqueue(MockResponse(body = "data"))
            val api = artifactClient(origin)
            lateinit var stream: InputStream

            assertEquals(100, api.downloadArtifact(artifactAt(origin)) {
                stream = it
                it.read()
            }.blockingGet())
            assertThrows(IOException::class.java) { stream.read() }

            val failure = IOException("Consumer failed")
            api.downloadArtifact(artifactAt(origin)) {
                stream = it
                throw failure
            }.test().awaitDone(5, SECONDS).assertError { it === failure }
            assertThrows(IOException::class.java) { stream.read() }
        }
    }

    test("reports HTTP errors and rejects insecure redirects before consuming bytes") {
        artifactServer().use { origin ->
            MockWebServer().use { target ->
                target.start()
                origin.enqueue(MockResponse(code = 404))
                origin.enqueue(redirect(target.url("/insecure").toString()))
                val download = artifactClient(origin).downloadArtifact(artifactAt(origin)) { it.read() }

                download.test().awaitDone(5, SECONDS).assertNoValues().assertError {
                    it is IOException && it.message == "Artifact download failed with HTTP 404"
                }
                download.test().awaitDone(5, SECONDS).assertNoValues().assertError(ProtocolException::class.java)
                assertEquals(0, target.requestCount)
            }
        }
    }

    test("delivers the first bytes before the full body and cancels pending reads on disposal") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse.Builder().body("x".repeat(32_768))
                .throttleBody(8192, 30, SECONDS).build())
            val reading = CountDownLatch(1)
            val cancelledRead = CountDownLatch(1)
            val observer = artifactClient(origin).downloadArtifact(artifactAt(origin)) {
                assertEquals(120, it.read())
                reading.countDown()
                try {
                    it.copyTo(java.io.OutputStream.nullOutputStream())
                } catch (error: IOException) {
                    cancelledRead.countDown()
                    throw error
                }
            }.test()

            try {
                assertTrue(reading.await(5, SECONDS))
            } finally {
                observer.dispose()
            }
            assertTrue(cancelledRead.await(5, SECONDS))
            observer.assertNoValues().assertNoErrors().assertNotComplete()
        }
    }

    test("rejects invalid artifact URLs without sending a request") {
        artifactServer().use { origin ->
            val api = artifactClient(origin)
            val url = origin.url("/artifact")
            listOf("not a URL", url.newBuilder().scheme("http").build().toString(),
                url.newBuilder().username("user").build().toString(),
                url.newBuilder().password("secret").build().toString()).forEach { invalid ->
                api.downloadArtifact(Artifact(invalid, "report", 0)) { it.read() }
                    .test().awaitDone(5, SECONDS).assertNoValues().assertError(IllegalArgumentException::class.java)
            }
            assertEquals(0, origin.requestCount)
        }
    }

    test("does not send a request when disposed on subscription") {
        artifactServer().use { origin ->
            artifactClient(origin).downloadArtifact(artifactAt(origin)) { it.read() }
                .test(true).assertNoValues().assertNoErrors().assertNotComplete()
            assertNull(origin.takeRequest(100, MILLISECONDS))
        }
    }

    test("does not send a nested download when disposed on subscription") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(body = "outer"))
            origin.enqueue(MockResponse(body = "nested"))
            val api = artifactClient(origin)
            val artifact = artifactAt(origin)
            val result = api.downloadArtifact(artifact) { body ->
                api.downloadArtifact(artifact) { it.read() }
                    .test(true).assertNoValues().assertNoErrors().assertNotComplete()
                body.reader().readText()
            }.blockingGet()

            assertEquals("outer", result)
            assertEquals(1, origin.requestCount)
        }
    }

    test("cancels a call when disposed during call creation") {
        val observer = TestObserver<Int>()
        val cancelled = CountDownLatch(1)
        val transport = OkHttpClient.Builder().eventListenerFactory {
            observer.dispose()
            object : EventListener() {
                override fun canceled(call: Call) {
                    cancelled.countDown()
                }
            }
        }.build()
        val api = CircleCIAPIClient("test-token", "https://circleci.com/api/", transport)

        api.downloadArtifact(Artifact("https://circleci.com/artifact", "report", 0)) { it.read() }
            .subscribe(observer)

        assertTrue(cancelled.await(5, SECONDS))
        observer.assertNoValues().assertNoErrors().assertNotComplete()
    }

    test("closes a response delivered during disposal without invoking the consumer") {
        val observer = TestObserver<Int>()
        val closed = CountDownLatch(1)
        val consumed = AtomicBoolean()
        val source = object : ForwardingSource(Buffer().writeUtf8("data")) {
            override fun close() {
                super.close()
                closed.countDown()
            }
        }.buffer()
        val transport = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                override fun callEnd(call: Call) {
                    observer.dispose()
                }
            })
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(source.asResponseBody()).build()
            }.build()
        val api = CircleCIAPIClient("test-token", "https://circleci.com/api/", transport)

        api.downloadArtifact(Artifact("https://circleci.com/artifact", "report", 0)) {
            consumed.set(true)
            it.read()
        }.subscribe(observer)

        assertTrue(closed.await(5, SECONDS))
        assertFalse(consumed.get())
        observer.assertNoValues().assertNoErrors().assertNotComplete()
    }

    test("rejects redirects with a missing or unresolvable location") {
        artifactServer().use { origin ->
            origin.enqueue(MockResponse(code = 302))
            origin.enqueue(redirect("https://[invalid]/"))
            val download = artifactClient(origin).downloadArtifact(artifactAt(origin)) { it.read() }
            repeat(2) {
                download.test().awaitDone(5, SECONDS).assertNoValues().assertError {
                    it is ProtocolException && it.message == "Invalid artifact redirect URL"
                }
            }
            assertEquals(2, origin.requestCount)
        }
    }

    test("follows at most twenty redirects") {
        artifactServer().use { origin ->
            repeat(20) { origin.enqueue(redirect("/artifact")) }
            origin.enqueue(MockResponse(body = "ok"))
            repeat(21) { origin.enqueue(redirect("/artifact")) }
            val download = artifactClient(origin).downloadArtifact(artifactAt(origin)) { it.reader().readText() }
            assertEquals("ok", download.blockingGet())
            download.test().awaitDone(5, SECONDS).assertNoValues().assertError {
                it is ProtocolException && it.message == "Too many artifact redirects"
            }
            assertEquals(42, origin.requestCount)
        }
    }

    test("reports an invalid location after following twenty redirects") {
        artifactServer().use { origin ->
            repeat(20) { origin.enqueue(redirect("/artifact")) }
            origin.enqueue(redirect("https://[invalid]/"))

            artifactClient(origin).downloadArtifact(artifactAt(origin)) { it.read() }
                .test().awaitDone(5, SECONDS).assertNoValues().assertError {
                    it is ProtocolException && it.message == "Invalid artifact redirect URL"
                }
            assertEquals(21, origin.requestCount)
        }
    }

    test("authenticates only documented CircleCI HTTPS origins") {
        val apiUrl = "https://circleci.com/api/".toHttpUrl()
        listOf("https://circleci.com/a", "https://dl.circleci.com/a",
            "https://output.circle-artifacts.com/a", "https://24-88881093-gh.circle-artifacts.com/a").forEach {
            assertTrue(canAuthenticateArtifact(it.toHttpUrl(), apiUrl), it)
        }
        listOf("http://dl.circleci.com/a", "https://dl.circleci.com:8443/a", "https://user@dl.circleci.com/a",
            "https://circle-artifacts.com/a", "https://dl.circleci.com.example.org/a",
            "https://fake-circle-artifacts.com/a", "https://bucket.s3.amazonaws.com/a").forEach {
            assertFalse(canAuthenticateArtifact(it.toHttpUrl(), apiUrl), it)
        }
        assertFalse(canAuthenticateArtifact("https://circleci.com/a".toHttpUrl(), "http://circleci.com:443/".toHttpUrl()))
    }
})

private val artifactCertificate = HeldCertificate.Builder()
    .addSubjectAlternativeName("localhost")
    .addSubjectAlternativeName("public-storage.example")
    .build()
private val artifactServerTls = HandshakeCertificates.Builder().heldCertificate(artifactCertificate).build()
private val artifactClientTls = HandshakeCertificates.Builder().addTrustedCertificate(artifactCertificate.certificate).build()

private fun artifactServer(address: InetAddress = InetAddress.getLoopbackAddress()) = MockWebServer().apply {
    useHttps(artifactServerTls.sslSocketFactory())
    start(address, 0)
}

private fun artifactClient(
    origin: MockWebServer,
    dispatcher: Dispatcher = Dispatcher(),
    storage: MockWebServer? = null,
): CircleCIAPIClient {
    val transport = artifactTransport().dispatcher(dispatcher).build()
    val allowedOrigins = listOfNotNull(origin, storage).map { it.url("/").toString() }.toSet()
    return CircleCIAPIClient("test-token", origin.url("/api/").toString(), transport,
        privateArtifactOrigins = allowedOrigins)
}

private fun artifactTransport() = OkHttpClient.Builder()
    .sslSocketFactory(artifactClientTls.sslSocketFactory(), artifactClientTls.trustManager)

private fun storageSocketFactory(publicAddress: InetAddress, port: Int) = object : SocketFactory() {
    override fun createSocket(): Socket = object : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val target = if (endpoint == InetSocketAddress(publicAddress, port)) {
                InetSocketAddress(InetAddress.getLoopbackAddress(), port)
            } else {
                assertTrue((endpoint as InetSocketAddress).address.isLoopbackAddress)
                endpoint
            }
            super.connect(target, timeout)
        }
    }

    override fun createSocket(host: String, port: Int): Socket = error("Expected an unconnected socket")
    override fun createSocket(host: InetAddress, port: Int): Socket = error("Expected an unconnected socket")
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        error("Expected an unconnected socket")
    override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int): Socket =
        error("Expected an unconnected socket")
}

private fun artifactAt(server: MockWebServer) = Artifact(server.url("/artifact").toString(), "report", 0)

private fun redirect(location: String, status: Int = 302) =
    MockResponse(code = status, headers = headersOf("Location", location))
