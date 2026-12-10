package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.User
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.io.InterruptedIOException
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
