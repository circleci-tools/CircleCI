package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

internal fun assertBoundedNotifications(
    pool: ResultNotifications,
    server: MockWebServer,
    count: Int,
    request: () -> Observable<String>
) {
    val entered = Semaphore(0)
    val release = CompletableFuture<Unit>()
    val callbacks = AtomicInteger()
    val subscriptions = CompositeDisposable()
    try {
        val results = List(count) { index ->
            val result = request().doOnNext {
                callbacks.incrementAndGet()
                entered.release()
                release.join()
            }.test().also(subscriptions::add)
            if (index < NOTIFICATION_WORKERS) assertTrue(entered.tryAcquire(5, SECONDS))
            result
        }
        repeat(count) { assertTrue(server.takeRequest(5, SECONDS) != null) }

        // Fill the remaining backlog with ready results without more network traffic.
        val queued = List(NOTIFICATION_CAPACITY - count) { index ->
            pool.deliver(Single.just(index)).test().also(subscriptions::add)
        }
        request().test().assertFailure(RejectedExecutionException::class.java)
        assertEquals(NOTIFICATION_WORKERS, callbacks.get())
        queued.forEach { it.assertEmpty() }
        queued.first().dispose()
        val replacement = pool.deliver(Single.just(-1)).test().also(subscriptions::add)
        replacement.assertEmpty()
        request().test().assertFailure(RejectedExecutionException::class.java)
        assertEquals(count, server.requestCount)

        release.complete(Unit)
        results.forEach { it.awaitDone(10, SECONDS).assertResult("ok") }
        assertEquals(count, callbacks.get())
        queued.first().assertEmpty()
        queued.drop(1).forEachIndexed { index, result -> result.awaitDone(5, SECONDS).assertResult(index + 1) }
        replacement.awaitDone(5, SECONDS).assertResult(-1)
    } finally {
        release.complete(Unit)
        subscriptions.dispose()
    }
}
