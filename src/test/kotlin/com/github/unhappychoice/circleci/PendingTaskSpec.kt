package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.observers.TestObserver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS

object PendingTaskSpec : Spek({
    test("rejection does not search the full queue when the emitter terminates") {
        withBusyExecutor { executor ->
            executor.execute {}
            Single.create<Unit> { emitter ->
                executor.enqueueArtifactDownload(emitter) { emitter.onSuccess(Unit) }
            }.test().assertError(RejectedExecutionException::class.java)
            assertEquals(0, executor.removals)
        }
    }

    test("replacing the cancellable before execute returns only cancels the active call") {
        withBusyExecutor { executor ->
            executor.afterSubmit = { executor.queue.remove().run() }
            var cancelled = false
            val observer = Single.create<Unit> { emitter ->
                executor.enqueueArtifactDownload(emitter) { emitter.setCancellable { cancelled = true } }
            }.test()
            observer.dispose()
            assertTrue(cancelled)
            assertEquals(0, executor.removals)
        }
    }

    test("worker completion does not search the queue") {
        withBusyExecutor { executor ->
            val observer = Completable.create { emitter ->
                val task = PendingTask(executor) { emitter.onComplete() }
                task.submit()
                emitter.setCancellable(task::cancel)
            }.test()
            executor.queue.remove().run()
            observer.assertComplete()
            assertEquals(0, executor.removals)
        }
    }

    test("cancellation before submission skips the executor") {
        withBusyExecutor { executor ->
            executor.beforeSubmit = { error("Cancelled task was submitted") }
            val task = PendingTask(executor) { error("Cancelled task ran") }
            task.cancel()
            task.submit()
            assertEquals(0, executor.removals)
        }
    }

    test("cancellation after dequeue prevents the action from running") {
        withBusyExecutor { executor ->
            val task = PendingTask(executor) { error("Cancelled task ran") }
            task.submit()
            val dequeued = executor.queue.remove()
            task.cancel()
            dequeued.run()
            assertEquals(1, executor.removals)
        }
    }

    test("disposal during submission frees the slot as soon as execute returns") {
        withBusyExecutor { executor ->
            val observer = TestObserver<Unit>()
            executor.beforeSubmit = observer::dispose
            Single.create<Unit> { emitter ->
                executor.enqueueArtifactDownload(emitter) { error("Cancelled task ran") }
            }.subscribe(observer)
            assertEquals(1, executor.queue.remainingCapacity())
            assertEquals(1, executor.removals)
        }
    }

    test("disposal after submission immediately frees the slot") {
        withBusyExecutor { executor ->
            val task = PendingTask(executor) { error("Cancelled task ran") }
            task.submit()
            task.cancel()
            assertEquals(1, executor.queue.remainingCapacity())
            assertEquals(1, executor.removals)
        }
    }
})

private fun withBusyExecutor(test: (CountingExecutor) -> Unit) {
    CountingExecutor().use { executor ->
        val release = CountDownLatch(1)
        executor.execute { release.await() }
        try {
            test(executor)
        } finally {
            release.countDown()
        }
    }
}

private class CountingExecutor : ThreadPoolExecutor(1, 1, 0, SECONDS, ArrayBlockingQueue(1)) {
    var removals = 0
    var beforeSubmit: () -> Unit = {}
    var afterSubmit: () -> Unit = {}

    override fun execute(command: Runnable) {
        beforeSubmit()
        super.execute(command)
        afterSubmit()
    }

    override fun remove(task: Runnable): Boolean {
        removals++
        return super.remove(task)
    }
}
