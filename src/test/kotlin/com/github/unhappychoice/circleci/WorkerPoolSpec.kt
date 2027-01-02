package com.github.unhappychoice.circleci

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

object WorkerPoolSpec : Spek({
    test("workers drain queued tasks, retire while idle and restart on demand") {
        WorkerPool(2, 1, threadFactory = ::Thread).use { pool ->
            pool.setKeepAliveTime(25, MILLISECONDS)
            val release = CountDownLatch(1)
            val workers = List(2) {
                pool.submit<Thread> {
                    release.await(5, SECONDS)
                    Thread.currentThread()
                }
            }
            val queued = try {
                pool.submit<Thread> { Thread.currentThread() }.also { assertEquals(1, pool.queue.size) }
            } finally {
                release.countDown()
            }

            val threads = workers.map { it.get(5, SECONDS) }
            assertTrue(queued.get(5, SECONDS) in threads)
            threads.forEach { it.join(5000) }
            assertEquals(0, pool.poolSize)
            assertFalse(pool.submit<Thread> { Thread.currentThread() }.get(5, SECONDS) in threads)
        }
    }

    test("a delayed rejection can enqueue work after the last worker retires") {
        val pool = BoundedExecutor(::Thread)
        try {
            pool.setKeepAliveTime(25, MILLISECONDS)
            pool.submit<Thread> { Thread.currentThread() }.get(5, SECONDS).join(5000)
            assertEquals(0, pool.poolSize)

            val task = FutureTask { Thread.currentThread() }
            val caller = CircleCIWorker({ pool.rejectedExecutionHandler.rejectedExecution(task, pool) }, "nested-poll")
            caller.start()
            assertNotSame(caller, task.get(5, SECONDS))
        } finally {
            pool.shutdownNow()
        }
    }
})
