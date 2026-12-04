package com.github.unhappychoice.circleci

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cache
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import kotlin.io.path.createTempDirectory
import java.util.concurrent.TimeUnit.SECONDS

object AuthenticatedTransportSpec : Spek({
    val api = CircleCIAPIClient("test-token")
    val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()

    fun OkHttpClient.withTestTls() = newBuilder()
        .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
        .build()

    test("V2 removes the token from cached response requests") {
        val directory = createTempDirectory("circleci-response-cache").toFile()
        try {
            Cache(directory, 1024 * 1024L).use { cache ->
                MockWebServer().use { origin ->
                    origin.start()
                    origin.enqueue(MockResponse(
                        headers = headersOf("Cache-Control", "max-age=60", "Vary", "Circle-Token"),
                        body = "cached",
                    ))
                    val client = api.okHttpV2.newBuilder().cache(cache).build()
                    val request = Request.Builder().url(origin.url("/me")).build()

                    client.newCall(request).execute().use { assertEquals("cached", it.body.string()) }
                    client.newCall(request).execute().use { response ->
                        assertEquals(200, response.code)
                        assertEquals("cached", response.body.string())
                        assertNull(response.request.header("Circle-Token"))
                        assertNull(requireNotNull(response.cacheResponse).request.header("Circle-Token"))
                    }
                    assertEquals(1, origin.requestCount)
                    assertEquals("test-token", origin.takeRequest(5, SECONDS)?.headers?.get("Circle-Token"))
                }
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    test("V2 removes the token from the prior response after an OkHttp retry") {
        MockWebServer().use { origin ->
            origin.start()
            origin.enqueue(MockResponse(code = 503, headers = headersOf("Retry-After", "0")))
            origin.enqueue(MockResponse())
            val request = Request.Builder().url(origin.url("/me")).build()

            api.okHttpV2.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
                val prior = requireNotNull(response.priorResponse)
                assertEquals(503, prior.code)
                assertNull(prior.request.header("Circle-Token"))
            }
            repeat(2) {
                assertEquals("test-token", origin.takeRequest(5, SECONDS)?.headers?.get("Circle-Token"))
            }
        }
    }

    test("V2 and V3 reuse an HTTPS connection with version-specific authentication") {
        MockWebServer().use { origin ->
            origin.useHttps(serverTls.sslSocketFactory())
            origin.start()
            origin.enqueue(MockResponse(body = """{"login":"test-user"}"""))
            origin.enqueue(MockResponse(body = """{"data":{"id":"run-id","attributes":{"phase":"queued","created_at":"2026-11-30T00:00:00Z","number":1}}}"""))
            val client = CircleCIAPIClient("test-token", origin.url("/api/").toString(), OkHttpClient().withTestTls())

            assertEquals("test-user", client.clientV2().getMe().blockingSingle().login)
            assertEquals("run-id", client.clientV3().getRun("run-id").blockingSingle().data.id)

            val v2 = origin.takeRequest(5, SECONDS)!!
            assertEquals("/api/v2/me", v2.target)
            assertEquals(0, v2.exchangeIndex)
            assertEquals("test-token", v2.headers["Circle-Token"])
            assertNull(v2.headers["Authorization"])

            val v3 = origin.takeRequest(5, SECONDS)!!
            assertEquals("/api/v3/runs/run-id", v3.target)
            assertEquals(1, v3.exchangeIndex)
            assertEquals("Bearer test-token", v3.headers["Authorization"])
            assertNull(v3.headers["Circle-Token"])
        }
    }

    listOf(false, true).forEach { downgrade ->
        val destination = if (downgrade) "HTTP" else "another HTTPS origin"

        test("V2 GET does not forward its token to $destination") {
            MockWebServer().use { origin ->
                MockWebServer().use { target ->
                    origin.useHttps(serverTls.sslSocketFactory())
                    if (!downgrade) target.useHttps(serverTls.sslSocketFactory())
                    origin.start()
                    target.start()
                    target.enqueue(MockResponse())
                    origin.enqueue(MockResponse(code = 302, headers = headersOf("Location", target.url("/me").toString())))

                    val request = Request.Builder().url(origin.url("/me")).build()
                    api.okHttpV2.withTestTls().newCall(request).execute().use { assertEquals(302, it.code) }

                    assertEquals("test-token", origin.takeRequest().headers["Circle-Token"])
                    assertEquals(1, origin.requestCount)
                    assertEquals(0, target.requestCount)
                }
            }
        }

        test("V1 POST does not forward its body on a 307 to $destination") {
            MockWebServer().use { origin ->
                MockWebServer().use { target ->
                    origin.useHttps(serverTls.sslSocketFactory())
                    if (!downgrade) target.useHttps(serverTls.sslSocketFactory())
                    origin.start()
                    target.start()
                    target.enqueue(MockResponse())
                    origin.enqueue(MockResponse(code = 307, headers = headersOf("Location", target.url("/ssh-key").toString())))

                    val body = """{"private_key":"test-private-key"}"""
                    val request = Request.Builder().url(origin.url("/ssh-key")).post(body.toRequestBody()).build()
                    api.okHttpV1.withTestTls().newCall(request).execute().use { assertEquals(307, it.code) }

                    val received = origin.takeRequest()
                    assertEquals("Basic dGVzdC10b2tlbjo=", received.headers["Authorization"])
                    assertEquals(body, received.body?.utf8())
                    assertEquals(1, origin.requestCount)
                    assertEquals(0, target.requestCount)
                }
            }
        }
    }

    test("V2 preserves authentication and explicit Accept-Encoding on the same HTTPS origin") {
        MockWebServer().use { origin ->
            origin.useHttps(serverTls.sslSocketFactory())
            origin.start()
            origin.enqueue(MockResponse())
            origin.enqueue(MockResponse(code = 302, headers = headersOf("Location", "/new-me")))
            origin.enqueue(MockResponse())

            val client = api.okHttpV2.withTestTls()
            val request = Request.Builder().url(origin.url("/me")).header("Accept-Encoding", "identity").build()
            repeat(2) {
                client.newCall(request).execute().use { assertEquals(200, it.code) }
            }

            assertEquals(3, origin.requestCount)
            listOf("/me", "/me", "/new-me").forEach { path ->
                val received = origin.takeRequest()
                assertEquals(path, received.target)
                assertEquals("test-token", received.headers["Circle-Token"])
                assertEquals("identity", received.headers["Accept-Encoding"])
            }
        }
    }

    test("Retrofit decodes a gzipped V2 response after an authenticated HTTPS redirect") {
        MockWebServer().use { origin ->
            origin.useHttps(serverTls.sslSocketFactory())
            origin.start()
            origin.enqueue(MockResponse(code = 302, headers = headersOf("Location", "/new-me")))
            val compressed = Buffer()
            GzipSink(compressed).buffer().use { it.writeUtf8("""{"login":"test-user"}""") }
            origin.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(compressed).build())

            val service = api.retrofitV2(origin.url("/").toString()).newBuilder()
                .client(api.okHttpV2.withTestTls())
                .build()
                .create(CircleCIAPIClientV2::class.java)

            assertEquals("test-user", service.getMe().blockingSingle().login)
            assertEquals(2, origin.requestCount)
            listOf("/me", "/new-me").forEach { path ->
                val received = origin.takeRequest()
                assertEquals(path, received.target)
                assertEquals("test-token", received.headers["Circle-Token"])
                assertEquals("gzip", received.headers["Accept-Encoding"])
            }
        }
    }
})
