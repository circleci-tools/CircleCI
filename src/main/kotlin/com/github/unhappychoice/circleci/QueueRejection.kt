package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS

internal class QueueRejection(message: String) : RejectedExecutionException(message)

internal const val REJECTION_WORKERS = 4
internal const val REJECTION_PENDING_LIMIT = 128

internal fun <T : Any> Single<T>.notifyResult(scheduler: Scheduler, polling: Boolean = false): Single<T> = Single.defer {
    // Poll admission can switch threads before the queue rejects a blocking retry.
    val caller = Thread.currentThread()
    flatMap(
        { Single.just(it).observeOn(scheduler) },
        { error ->
            val failure = Single.error<T>(error)
            when {
                error !is QueueRejection -> failure.observeOn(scheduler)
                caller is RejectionThread || Thread.currentThread() is RejectionThread -> failure
                polling && caller is PollAdmissionThread -> failure
                polling -> failure.observeOn(rejectionScheduler).subscribeOn(pollAdmissionScheduler)
                else -> failure.observeOn(rejectionScheduler)
            }
        },
    )
}

// Bound the producers too: a caller-runs fallback on Schedulers.io() would still
// allocate a new I/O worker for every blocked poll rejection.
internal val pollAdmissionScheduler = Schedulers.from(object : BoundedExecutor(::PollAdmissionThread) {
    override fun execute(task: Runnable) {
        // All admission workers may be waiting for blocking retries from inline rejection callbacks.
        if (Thread.currentThread() is PollAdmissionThread) task.run() else super.execute(task)
    }
})
private val rejectionScheduler = Schedulers.from(BoundedExecutor(::RejectionThread))

private class PollAdmissionThread(task: Runnable) : Thread(task, "CircleCI-poll-admission")

private class RejectionThread(task: Runnable) : Thread(task, "CircleCI-queue-rejection")

internal open class CircleCIWorker(task: Runnable, name: String) : Thread(task, name) {
    init {
        isDaemon = true
    }
}

internal class PollTimerThread(task: Runnable) : CircleCIWorker(task, "CircleCI-poll-timer")

internal open class BoundedExecutor(threadFactory: (Runnable) -> Thread) : WorkerPool(
    REJECTION_WORKERS, REJECTION_PENDING_LIMIT,
    rejectionHandler = { task, pool ->
        when (Thread.currentThread()) {
            // Retry the same repeat without blocking deadlines or retaining cancelled waits.
            is PollTimerThread -> pollTimerScheduler.scheduleDirect({
                if (task !is Future<*> || !task.isCancelled) pool.execute(task)
            }, 10, MILLISECONDS)
            is CircleCIWorker -> pool.enqueueWithoutRunningCallback(task)
            else -> task.run()
        }
    },
    threadFactory = { task -> threadFactory(task).apply { isDaemon = true } },
) {
    override fun <T> newTaskFor(task: Runnable, result: T) = newTaskFor(Executors.callable(task, result))

    override fun <T> newTaskFor(task: Callable<T>): FutureTask<T> = object : FutureTask<T>(task) {
        override fun done() {
            if (isCancelled) remove(this)
        }
    }

    override fun execute(task: Runnable) {
        super.execute(task)
        // A timer retry can enqueue the future after cancellation already ran done().
        if (task is Future<*> && task.isCancelled) remove(task)
    }
}

// A nested subscription from another pool must not run subscriber code on its worker.
private fun ThreadPoolExecutor.enqueueWithoutRunningCallback(task: Runnable) {
    var interrupted = false
    while (true) {
        try {
            queue.put(task)
            // Direct insertion bypasses execute's worker check if the last worker timed out.
            if (poolSize == 0) prestartCoreThread()
            if (interrupted) Thread.currentThread().interrupt()
            return
        } catch (_: InterruptedException) {
            interrupted = true
        }
    }
}
