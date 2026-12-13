package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.User
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

object ApiCallTimeoutSpec : Spek({
    test("sets the default call deadline on the authenticated transport") {
        val api = CircleCIAPIClient("test-token")

        assertEquals(30_000, api.okHttpV1.callTimeoutMillis)
        assertEquals(30_000, api.okHttpV2.callTimeoutMillis)
    }

    test("times out a response body that keeps sending data within the read timeout") {
        MockWebServer().use { server ->
            server.start()
            val workflows = """{"items":[],"next_page_token":null}"""
            val body = workflows + " ".repeat(1_000)
            server.enqueue(MockResponse.Builder().chunkedBody(body, 16)
                .throttleBody(workflows.length.toLong(), 100, MILLISECONDS).build())
            val transport = OkHttpClient.Builder().callTimeout(500, MILLISECONDS).readTimeout(2, SECONDS).build()
            val api = CircleCIAPIClient("test-token", server.url("/api/").toString(), transport)

            api.clientV2().getPipelineWorkflows("pipeline-id").test()
                .assertNoValues()
                .assertError { it is InterruptedIOException && it.message == "timeout" }
        }
    }

    test("delivers one async call timeout while waiting for response headers") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body(userResponse).headersDelay(1, SECONDS).build())
            val transport = OkHttpClient.Builder().callTimeout(500, MILLISECONDS).readTimeout(2, SECONDS).build()
            val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)

            api.clientV2().getMe().test()
                .awaitDone(5, SECONDS)
                .assertNoValues()
                .assertNotComplete()
                .assertError { it is InterruptedIOException && it.message == "timeout" }
            assertEquals("/api/v2/me", server.takeRequest(0, MILLISECONDS)?.target)
        }
    }

    test("times out a synchronous V2 call while DNS is blocked") {
        MockWebServer().use { server ->
            val dns = StalledFirstLookup()
            val api = CircleCIAPIClient("test-token", server.dnsTestUrl(), dns.transport())
            try {
                val result = CompletableFuture.supplyAsync { api.clientV2().getMe().test() }

                assertTrue(dns.started.await(5, SECONDS))
                result.get(5, SECONDS)
                    .assertNoValues()
                    .assertNotComplete()
                    .assertError(InterruptedIOException::class.java)
                assertEquals(1L, dns.finished.count)
            } finally {
                dns.release.release()
            }
        }
    }

    test("releases an async V2 dispatcher slot while the timed-out resolver is blocked") {
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = userResponse))
            val dns = StalledFirstLookup()
            val dispatcher = Dispatcher().apply { maxRequests = 1 }
            val api = CircleCIAPIClient.async("test-token", server.dnsTestUrl(), dns.transport(dispatcher))
            try {
                val first = api.clientV2().getMe().test()
                assertTrue(dns.started.await(5, SECONDS))
                assertEquals(1, dispatcher.runningCallsCount())
                val next = api.clientV2().getMe().test()

                first.awaitDone(5, SECONDS)
                    .assertNoValues()
                    .assertNotComplete()
                    .assertError(InterruptedIOException::class.java)
                next.awaitDone(5, SECONDS)
                    .assertResult(User("user-id", "test-login", "Test User"))
                assertEquals(1L, dns.finished.count)
                assertEquals(1, server.requestCount)
            } finally {
                dns.release.release()
            }
        }
    }

    test("decodes a response that completes within the default deadline") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = userResponse))
            val api = CircleCIAPIClient("test-token", server.url("/api/").toString())

            assertEquals(User("user-id", "test-login", "Test User"), api.clientV2().getMe().blockingSingle())
        }
    }
})

private const val userResponse = """{"id":"user-id","login":"test-login","name":"Test User"}"""

private fun MockWebServer.dnsTestUrl(): String {
    start()
    return url("/api/").newBuilder().host("circleci.test").build().toString()
}

private class StalledFirstLookup : Dns {
    val started = CountDownLatch(1)
    val finished = CountDownLatch(1)
    val release = Semaphore(0)

    override fun lookup(hostname: String): List<InetAddress> {
        if (started.count > 0) {
            started.countDown()
            release.acquireUninterruptibly()
            finished.countDown()
        }
        return listOf(InetAddress.getLoopbackAddress())
    }

    fun transport(dispatcher: Dispatcher = Dispatcher()): OkHttpClient = OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .proxy(Proxy.NO_PROXY)
        .callTimeout(500, MILLISECONDS)
        .dns(this)
        .build()
}
