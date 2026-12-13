package com.github.unhappychoice.circleci

import java.time.Duration
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object CircleCIAPIClientSpec : Spek({
    val serverOrigin = "https://ci.example.com"
    val pendingLimitFactories = mapOf<String, (Int) -> Any>(
        "Cloud async" to { CircleCIAPIClient.async("token", maxPendingCalls = it) },
        "Server async" to { CircleCIAPIClient.serverAsync("token", serverOrigin, maxPendingCalls = it) },
    )

    pendingLimitFactories.forEach { (client, create) ->
        test("$client accepts a zero pending-call limit with default artifact settings") {
            create(0)
        }

        test("$client rejects a negative pending-call limit") {
            val error = assertThrows(IllegalArgumentException::class.java) { create(-1) }
            assertEquals("maxPendingCalls must be non-negative", error.message)
        }
    }

    val maxTimeout = Duration.ofMillis(Int.MAX_VALUE.toLong())
    val timeoutFactories = mapOf<String, (Duration) -> Any>(
        "Cloud" to { CircleCIAPIClient("token", it) },
        "Cloud async" to { CircleCIAPIClient.async("token", it) },
        "Server" to { CircleCIAPIClient.server("token", serverOrigin, it) },
        "Server async" to { CircleCIAPIClient.serverAsync("token", serverOrigin, it) },
        "Cloud async with a pending-call limit" to {
            CircleCIAPIClient.async("token", maxPendingCalls = 1, artifactDownloadTimeout = it)
        },
        "Server async with a pending-call limit" to {
            CircleCIAPIClient.serverAsync("token", serverOrigin, maxPendingCalls = 1, artifactDownloadTimeout = it)
        },
    )

    timeoutFactories.forEach { (client, create) ->
        test("$client accepts the minimum artifact download timeout") {
            create(Duration.ofMillis(1))
        }

        test("$client rejects artifact download timeouts below one millisecond") {
            listOf(Duration.ofMillis(-1), Duration.ZERO, Duration.ofNanos(999_999)).forEach { timeout ->
                assertThrows(IllegalArgumentException::class.java) { create(timeout) }
            }
        }

        test("$client accepts the maximum artifact download timeout in whole milliseconds") {
            create(maxTimeout)
            create(maxTimeout.plusNanos(999_999))
        }

        test("$client rejects artifact download timeouts above the maximum and reports the supported range") {
            listOf(maxTimeout.plusMillis(1), Duration.ofSeconds(Long.MAX_VALUE)).forEach { timeout ->
                val error = assertThrows(IllegalArgumentException::class.java) { create(timeout) }
                assertEquals(
                    "Artifact download timeout must be between 1 and 2147483647 ms after truncation to whole milliseconds",
                    error.message,
                )
            }
        }
    }

    val accessors = mapOf<String, (CircleCIAPIClient) -> Any>(
        "v1" to CircleCIAPIClient::client,
        "v1.1" to CircleCIAPIClient::client1_1,
        "v2" to CircleCIAPIClient::clientV2,
        "v3" to CircleCIAPIClient::clientV3
    )

    accessors.forEach { (version, accessor) ->
        group(version) {
            test("reuses the service on repeated calls") {
                val client = CircleCIAPIClient("token")
                assertSame(accessor(client), accessor(client))
            }

            test("creates separate services for separate clients") {
                assertNotSame(accessor(CircleCIAPIClient("token")), accessor(CircleCIAPIClient("token")))
            }

            test("reuses the service on concurrent first calls") {
                val client = CircleCIAPIClient("token")
                val barrier = CyclicBarrier(4)
                val executor = Executors.newFixedThreadPool(4)
                try {
                    val calls = List(4) {
                        executor.submit<Any> {
                            barrier.await(10, SECONDS)
                            accessor(client)
                        }
                    }
                    val services = calls.map { it.get(10, SECONDS) }
                    services.forEach { assertSame(services.first(), it) }
                } finally {
                    executor.shutdownNow()
                }
            }
        }
    }

    test("returns the same v1.1 service through the legacy alias") {
        val client = CircleCIAPIClient("token")
        assertSame(client.client1_1(), client.clinet1_1())
    }
})
