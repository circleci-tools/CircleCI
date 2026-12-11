package com.github.unhappychoice.circleci

import okhttp3.Dns
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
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

internal class ArtifactDeadlineDns(
  private val delegate: Dns,
  private val executor: Executor = artifactDnsExecutor,
) : Dns {
  override fun lookup(hostname: String): List<InetAddress> {
    val deadline = checkNotNull(callDeadline.get())
    remainingNanos(deadline)
    val lookup = FutureTask { delegate.lookup(hostname) }
    try {
      executor.execute(lookup)
    } catch (error: RejectedExecutionException) {
      throw IOException("Artifact DNS resolver is busy", error)
    }
    try {
      return lookup.get(remainingNanos(deadline), NANOSECONDS)
    } catch (error: TimeoutException) {
      throw timeout().apply { initCause(error) }
    } catch (error: ExecutionException) {
      throw error.cause!!
    } catch (error: InterruptedException) {
      Thread.currentThread().interrupt()
      throw InterruptedIOException("Artifact DNS lookup interrupted").apply { initCause(error) }
    } finally {
      lookup.cancel(true)
    }
  }

  fun <T> withTimeout(timeoutMillis: Long, execute: () -> T): T {
    val previous = callDeadline.get()
    callDeadline.set(System.nanoTime() + MILLISECONDS.toNanos(timeoutMillis))
    try {
      return execute()
    } finally {
      if (previous == null) callDeadline.remove() else callDeadline.set(previous)
    }
  }

  // Synchronous OkHttp lookups run on the call thread. Keep the DNS instance stable for connection reuse.
  private val callDeadline = ThreadLocal<Long>()

  private fun remainingNanos(deadline: Long): Long {
    val remaining = deadline - System.nanoTime()
    if (remaining <= 0) throw timeout()
    return remaining
  }

  private fun timeout() = InterruptedIOException("Artifact DNS lookup timed out")
}

// Leave room for fresh lookups when a full batch of stalled resolvers ignores interruption.
private val artifactDnsExecutor = ThreadPoolExecutor(
  0, ARTIFACT_DOWNLOAD_LIMIT * 2, 60, SECONDS, SynchronousQueue(),
) { task -> Thread(task, "CircleCI-artifact-dns").apply { isDaemon = true } }
