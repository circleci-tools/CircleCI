package com.github.unhappychoice.circleci

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionHandler
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS

internal open class WorkerPool(
    workers: Int,
    capacity: Int,
    rejectionHandler: RejectedExecutionHandler = AbortPolicy(),
    threadFactory: ThreadFactory,
) : ThreadPoolExecutor(
    workers, workers, 60, SECONDS, ArrayBlockingQueue(capacity), threadFactory, rejectionHandler,
) {
    init {
        allowCoreThreadTimeOut(true)
    }
}
