package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek

object AwaitCancellationSpec : Spek({
    listOf("Observable", "Completable").forEach { type ->
        test("cancelling $type awaits releases every worker blocked after response delivery") {
            val started = CountDownLatch(8)
            val exited = CountDownLatch(8)
            val gate = CountDownLatch(1)
            MockWebServer().use { server ->
                repeat(9) { server.enqueue(MockResponse(body = """{"id":"user-id","login":"octocat","name":"The Octocat"}""")) }
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                runBlocking {
                    val calls = List(8) {
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            val source = client.getMe().map {
                                started.countDown()
                                try {
                                    gate.await()
                                } finally {
                                    exited.countDown()
                                }
                                it
                            }
                            if (type == "Observable") source.await() else source.ignoreElements().await()
                        }
                    }
                    try {
                        assertTrue(started.await(5, SECONDS))
                        calls.forEach { it.cancelAndJoin() }
                        assertEquals("octocat", withTimeoutOrNull(5_000) { client.getMe().await().login })
                        assertTrue(exited.await(5, SECONDS))
                    } finally {
                        gate.countDown()
                    }
                }
            }
        }
    }

    test("cancelled awaits suppress late interruptions but report unrelated I/O errors") {
        val previous = RxJavaPlugins.getErrorHandler()
        val errors = mutableListOf<Throwable>()
        val failure = IOException("Connection lost")
        RxJavaPlugins.setErrorHandler { errors.add(it) }
        try {
            listOf(InterruptedException(), InterruptedIOException(), failure).forEach { error ->
                deliverAfterCancellation(error)
            }
            assertEquals(listOf(failure), errors.map { it.cause })
        } finally {
            RxJavaPlugins.setErrorHandler(previous)
        }
    }

    test("an interruption from an uncancelled source propagates to the caller") {
        val source = Observable.error<Int>(InterruptedException())
        assertThrows(InterruptedException::class.java) { runBlocking { source.await() } }
        assertThrows(InterruptedException::class.java) { runBlocking { source.ignoreElements().await() } }
    }

    test("late cancellation leaves the next subscription on the same worker uninterrupted") {
        val subscribed = CountDownLatch(1)
        val started = CountDownLatch(8)
        val gate = CountDownLatch(1)
        runBlocking {
            val first = launch(start = CoroutineStart.UNDISPATCHED) {
                Observable.never<Int>().doOnSubscribe { subscribed.countDown() }.await()
            }
            try {
                assertTrue(subscribed.await(5, SECONDS))
                val next = List(8) {
                    async(start = CoroutineStart.UNDISPATCHED) {
                        Observable.fromCallable {
                            started.countDown()
                            gate.await()
                            Thread.currentThread().isInterrupted
                        }.await()
                    }
                }
                assertTrue(started.await(5, SECONDS))
                first.cancelAndJoin()
                gate.countDown()
                assertEquals(List(8) { false }, withTimeoutOrNull(5_000) { next.awaitAll() })
            } finally {
                gate.countDown()
                first.cancel()
            }
        }
    }
})

private fun deliverAfterCancellation(error: Throwable) = runBlocking {
    val subscribed = CompletableDeferred<(Throwable) -> Unit>()
    val source = Observable.unsafeCreate<Int> { observer ->
        observer.onSubscribe(Disposable.empty())
        subscribed.complete(observer::onError)
    }
    val job = launch { source.await() }
    val onError = withTimeout(5_000) { subscribed.await() }
    job.cancelAndJoin()
    onError(error)
}
