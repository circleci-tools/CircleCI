package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Maybe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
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

    test("cancelling a queued notification immediately frees its reservation once") {
        val slots = Semaphore(0)
        ManualExecutor().use { executor ->
            val slot = ResultNotifications.Slot(slots, executor)
            slot.execute { error("Cancelled notification ran") }
            slot.cancel()
            slot.cancel()

            assertNull(executor.queue.poll())
            assertEquals(1, slots.availablePermits())
        }
    }

    test("terminal cleanup skips queue removal and leaves release to the worker") {
        val slots = Semaphore(0)
        ManualExecutor().use { executor ->
            val slot = ResultNotifications.Slot(slots, executor)
            slot.execute {
                slot.cancel()
                assertEquals(0, slots.availablePermits())
            }
            executor.queue.remove().run()

            assertEquals(0, executor.removeCalls)
            assertEquals(1, slots.availablePermits())
        }
    }

    test("cancelling a blocked callback skips queue removal and waits for its return to release") {
        val slots = Semaphore(0)
        val entered = CompletableFuture<Unit>()
        val resume = CompletableFuture<Unit>()
        ManualExecutor().use { executor ->
            val slot = ResultNotifications.Slot(slots, executor)
            slot.execute {
                entered.complete(Unit)
                resume.join()
            }
            val worker = CompletableFuture.runAsync(executor.queue.remove())
            try {
                entered.get(5, SECONDS)
                slot.cancel()
                assertEquals(0, executor.removeCalls)
                assertEquals(0, slots.availablePermits())
            } finally {
                resume.complete(Unit)
                worker.get(5, SECONDS)
            }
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
    var removeCalls = 0
        private set

    override fun remove(task: Runnable): Boolean {
        removeCalls++
        return super.remove(task)
    }

    override fun execute(command: Runnable) {
        queue.add(command)
    }
}
