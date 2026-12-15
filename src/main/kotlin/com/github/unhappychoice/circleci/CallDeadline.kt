package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException

internal class CallDeadline(timeoutMillis: Long, private val pending: SerialDisposable) {
  private val deadline = System.nanoTime() + MILLISECONDS.toNanos(timeoutMillis)

  fun <T> run(
    executor: Executor,
    operation: String,
    busyMessage: String,
    cancellationMessage: String = "$operation cancelled",
    work: () -> T,
  ): T {
    remainingNanos(operation)
    val task = FutureTask { work() }
    try {
      if (!pending.set(Disposable.fromFuture(task, true))) throw InterruptedIOException(cancellationMessage)
      executor.execute(task)
      return task.get(remainingNanos(operation), NANOSECONDS).also { remainingNanos(operation) }
    } catch (error: RejectedExecutionException) {
      throw IOException(busyMessage, error)
    } catch (error: CancellationException) {
      throw InterruptedIOException(cancellationMessage).apply { initCause(error) }
    } catch (error: TimeoutException) {
      throw InterruptedIOException("$operation timed out").apply { initCause(error) }
    } catch (error: ExecutionException) {
      throw error.cause!!
    } catch (error: InterruptedException) {
      Thread.currentThread().interrupt()
      throw InterruptedIOException("$operation interrupted").apply { initCause(error) }
    } finally {
      pending.set(null)
    }
  }

  private fun remainingNanos(operation: String): Long {
    val remaining = deadline - System.nanoTime()
    if (remaining <= 0) throw InterruptedIOException("$operation timed out")
    return remaining
  }
}

internal fun deadlineExecutor(name: String, maxWorkers: Int): Executor = ThreadPoolExecutor(
  0, maxWorkers, 60, SECONDS, SynchronousQueue(),
) { task -> Thread(task, name).apply { isDaemon = true } }
