package com.github.unhappychoice.circleci

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import retrofit2.HttpException

object ErrorResponseBodySpec : Spek({
    fun getMeError(response: MockResponse): HttpException = MockWebServer().use { server ->
        server.start()
        server.enqueue(response)
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())
        assertThrows(HttpException::class.java) { client.clientV2().getMe().blockingSingle() }
    }

    val prefix = "é".repeat(32 * 1024)
    val oversizedBody = prefix + "discarded".repeat(16 * 1024)

    test("retains only the first 64 KiB of a chunked HTTP error") {
        val error = getMeError(MockResponse.Builder()
            .code(502)
            .addHeader("X-Request-Id", "chunked-error")
            .chunkedBody(oversizedBody, 1024)
            .build())

        assertEquals(502, error.code())
        val response = requireNotNull(error.response())
        assertEquals("chunked-error", response.headers()["X-Request-Id"])
        assertEquals("chunked", response.headers()["Transfer-Encoding"])
        assertEquals(prefix, requireNotNull(response.errorBody()).string())
    }

    test("applies the byte limit after transparent gzip decompression") {
        val compressed = Buffer()
        GzipSink(compressed).buffer().use { it.writeUtf8(oversizedBody) }
        val error = getMeError(MockResponse.Builder()
            .code(502)
            .addHeader("Content-Encoding", "gzip")
            .body(compressed)
            .build())

        assertEquals(502, error.code())
        assertEquals(prefix, requireNotNull(error.response()?.errorBody()).string())
    }

    test("preserves the HTTP status and Retry-After when the error body is truncated") {
        val error = getMeError(MockResponse.Builder()
            .code(429)
            .addHeader("Retry-After", "60")
            .body("""{"message":"Rate limit exceeded"}""")
            .onResponseBody(SocketEffect.CloseSocket())
            .build())

        assertEquals(429, error.code())
        val response = requireNotNull(error.response())
        assertEquals("60", response.headers()["Retry-After"])
        assertEquals("", requireNotNull(response.errorBody()).string())
    }

    test("preserves the complete JSON error body and headers within the limit") {
        val json = """{"message":"Invalid token"}"""
        val error = getMeError(MockResponse.Builder()
            .code(401)
            .addHeader("Content-Type", "application/json")
            .body(json)
            .build())

        assertEquals(401, error.code())
        val response = requireNotNull(error.response())
        assertEquals("application/json", response.headers()["Content-Type"])
        assertEquals(json.length.toString(), response.headers()["Content-Length"])
        assertEquals(json, requireNotNull(response.errorBody()).string())
    }
})
