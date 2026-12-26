package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.subjects.SingleSubject
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.SECONDS

object DisposalPoolSpec : Spek({
    test("disposing a completed subscription returns its slot only once") {
        val pool = DisposalPool("test")
        val completed = pool.bind(Single.just(Unit)).test().assertResult(Unit)

        completed.dispose()

        pool.assertAvailableSlots(DISPOSAL_CAPACITY)
    }

    test("completion during disposal keeps the slot reserved until disposal finishes") {
        val pool = DisposalPool("test")
        val source = SingleSubject.create<Unit>()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val subscription = pool.bind(source.doOnDispose {
            started.countDown()
            release.await(10, SECONDS)
        }).test()

        try {
            subscription.dispose()
            assertTrue(started.await(5, SECONDS))
            source.onSuccess(Unit)
            pool.assertAvailableSlots(DISPOSAL_CAPACITY - 1)
        } finally {
            release.countDown()
        }
    }
})

private fun DisposalPool.assertAvailableSlots(count: Int) {
    val source = SingleSubject.create<Unit>()
    val subscriptions = List(count) { bind(source).test().assertEmpty() }
    bind(source).test().assertFailure(RejectedExecutionException::class.java)
    source.onSuccess(Unit)
    subscriptions.forEach { it.assertResult(Unit) }
}
