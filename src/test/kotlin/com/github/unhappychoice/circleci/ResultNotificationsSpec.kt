package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Maybe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS

object ResultNotificationsSpec : Spek({
    test("overload errors delivered outside the notification pool release their reservations") {
        val pool = ResultNotifications("test")
        val rejected = pool.reserve { Maybe.error<Unit>(AsyncCallOverloadException(0)) }

        repeat(NOTIFICATION_CAPACITY + 1) {
            rejected.test().assertFailure(AsyncCallOverloadException::class.java)
        }
    }

    test("cancelling before scheduling releases the reservation once and ignores late delivery") {
        val slots = Semaphore(0)
        ManualExecutor().use { executor ->
            val slot = ResultNotifications.Slot(slots, executor)
            slot.cancel()
            slot.cancel()
            slot.execute { error("Cancelled notification ran") }

            assertNull(executor.queue.poll())
            assertEquals(1, slots.availablePermits())
        }
    }

    test("cancelling after dequeue leaves release to the worker and skips the callback") {
        val slots = Semaphore(0)
        ManualExecutor().use { executor ->
            val slot = ResultNotifications.Slot(slots, executor)
            slot.execute { error("Cancelled notification ran") }
            val task = executor.queue.remove()

            slot.cancel()
            assertEquals(0, slots.availablePermits())
            task.run()
            assertEquals(1, slots.availablePermits())
        }
    }
})

private class ManualExecutor : ThreadPoolExecutor(1, 1, 0, SECONDS, ArrayBlockingQueue(1)) {
    override fun execute(command: Runnable) {
        queue.add(command)
    }
}
