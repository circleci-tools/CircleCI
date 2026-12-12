package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.SerialDisposable
import okhttp3.Dns
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

object ArtifactDeadlineDnsSpec : Spek({
    test("does not submit DNS resolution for an already disposed download") {
        val pendingLookup = SerialDisposable().apply { dispose() }
        val executor = Executor { error("Unexpected DNS submission") }
        val dns = ArtifactDeadlineDns(Dns { error("Unexpected DNS lookup") }, executor)

        val error = assertThrows(InterruptedIOException::class.java) {
            dns.withTimeout(5_000, pendingLookup) { dns.lookup("storage.example") }
        }
        assertEquals("Artifact DNS lookup cancelled", error.message)
    }

    test("does not start DNS resolution after the deadline expires") {
        val dns = ArtifactDeadlineDns(Dns { error("Unexpected DNS lookup") })

        assertThrows(InterruptedIOException::class.java) {
            dns.withTimeout(0) { dns.lookup("storage.example") }
        }
    }

    test("propagates the resolver failure to the caller") {
        val failure = UnknownHostException("storage.example")
        val dns = ArtifactDeadlineDns(Dns { throw failure })

        val error = assertThrows(UnknownHostException::class.java) {
            dns.withTimeout(5_000) { dns.lookup("storage.example") }
        }
        assertSame(failure, error)
    }

    test("reports a rejected resolver submission as an I/O failure") {
        val executor = Executor { throw RejectedExecutionException() }
        val dns = ArtifactDeadlineDns(Dns { error("Unexpected DNS lookup") }, executor)

        val error = assertThrows(IOException::class.java) {
            dns.withTimeout(5_000) { dns.lookup("storage.example") }
        }
        assertTrue(error.cause is RejectedExecutionException)
    }

    test("preserves the caller's interrupt status when DNS is interrupted") {
        val releaseResolver = CountDownLatch(1)
        val dns = ArtifactDeadlineDns(Dns {
            releaseResolver.await()
            listOf(InetAddress.getLoopbackAddress())
        })

        Thread.currentThread().interrupt()
        try {
            val error = assertThrows(InterruptedIOException::class.java) {
                dns.withTimeout(5_000) { dns.lookup("storage.example") }
            }
            assertTrue(error.cause is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
            releaseResolver.countDown()
        }
    }

    test("restores the outer deadline after a nested call") {
        val addresses = listOf(InetAddress.getLoopbackAddress())
        val dns = ArtifactDeadlineDns(Dns { addresses })

        dns.withTimeout(5_000) {
            assertThrows(InterruptedIOException::class.java) {
                dns.withTimeout(0) { dns.lookup("storage.example") }
            }
            assertSame(addresses, dns.lookup("storage.example"))
        }
        assertThrows(IllegalStateException::class.java) { dns.lookup("storage.example") }
    }
})
