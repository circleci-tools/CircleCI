package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS

internal val apiNotifications = ResultNotifications("api")
internal val artifactNotifications = ResultNotifications("artifact")
internal val pollNotifications = ResultNotifications("poll")

internal const val NOTIFICATION_WORKERS = 16
internal const val NOTIFICATION_CAPACITY = NOTIFICATION_WORKERS + 512

internal class ResultNotifications(private val name: String) {
    private val slots = Semaphore(NOTIFICATION_CAPACITY)
    private val executor = ThreadPoolExecutor(
        NOTIFICATION_WORKERS, NOTIFICATION_WORKERS, 60, SECONDS, ArrayBlockingQueue(NOTIFICATION_CAPACITY)
    ) { task ->
        Thread(task, "CircleCI-$name-notification").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    fun <T : Any> deliver(source: Single<T>, polling: Boolean = false): Single<T> =
        reserve { source.notifyResult(it, polling).toMaybe() }.toSingle()

    // Reserve before starting work. Each Maybe schedules at most one terminal notification.
    fun <T : Any> reserve(source: (Scheduler) -> Maybe<T>): Maybe<T> = Maybe.defer {
        if (!slots.tryAcquire()) return@defer Maybe.error(RejectedExecutionException("$name notification queue is full"))
        val slot = Slot(slots, executor)
        // Overload errors bypass the notification worker and must also release the reservation.
        source(Schedulers.from(slot)).doFinally(slot::cancel)
    }

    class Slot(private val slots: Semaphore, private val executor: ThreadPoolExecutor) : Executor, Runnable {
        private var cancelled = false
        private var started = false
        private var notification: Runnable? = null

        @Synchronized
        override fun execute(command: Runnable) {
            if (cancelled) return
            notification = command
            executor.execute(this)
        }

        override fun run() {
            try {
                val command = synchronized(this) {
                    started = true
                    if (cancelled) null else notification
                }
                command?.run()
            } finally {
                slots.release()
            }
        }

        @Synchronized
        fun cancel() {
            if (cancelled) return
            cancelled = true
            if (started) return
            // Once dequeued, only the worker can release the slot, even during a blocked callback.
            if (notification == null || executor.remove(this)) slots.release()
        }
    }
}
