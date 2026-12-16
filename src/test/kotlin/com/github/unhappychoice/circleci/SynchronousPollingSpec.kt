package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object SynchronousPollingSpec : Spek({
    test("a subscription disposed up front skips the stop check and request") {
        synchronousPoll<String>({ error("Unexpected stop check") }) { error("Unexpected request") }
            .test(true)
            .assertEmpty()
    }

    test("a poll already stopped at subscription stays idle until disposed") {
        var checks = 0
        val stopped = {
            checks++
            true
        }
        val poll = synchronousPoll<String>(stopped) { error("Unexpected request") }.test()
        try {
            assertEquals(1, checks)
            poll.assertEmpty()
        } finally {
            poll.dispose()
        }
    }

    test("a plain stop predicate allows an active request without a cancellation registry") {
        synchronousPoll({ false }) { Observable.just("result") }
            .test()
            .awaitDone(5, SECONDS)
            .assertResult("result")
    }
})
