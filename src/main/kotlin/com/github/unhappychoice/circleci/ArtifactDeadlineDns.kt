package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import okhttp3.Dns
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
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

internal class ArtifactDeadlineDns(
  private val delegate: Dns,
  private val executor: Executor = artifactDnsExecutor,
) : Dns {
  override fun lookup(hostname: String): List<InetAddress> {
    val (deadline, pendingLookup) = checkNotNull(callScope.get())
    remainingNanos(deadline)
    val lookup = FutureTask { delegate.lookup(hostname) }
    try {
      if (!pendingLookup.set(Disposable.fromFuture(lookup, true))) throw cancelled()
      executor.execute(lookup)
      return lookup.get(remainingNanos(deadline), NANOSECONDS)
    } catch (error: RejectedExecutionException) {
      throw IOException("Artifact DNS resolver is busy", error)
    } catch (error: CancellationException) {
      throw cancelled().apply { initCause(error) }
    } catch (error: TimeoutException) {
      throw timeout().apply { initCause(error) }
    } catch (error: ExecutionException) {
      throw error.cause!!
    } catch (error: InterruptedException) {
      Thread.currentThread().interrupt()
      throw InterruptedIOException("Artifact DNS lookup interrupted").apply { initCause(error) }
    } finally {
      pendingLookup.set(null)
    }
  }

  fun <T> withTimeout(
    timeoutMillis: Long,
    pendingLookup: SerialDisposable = SerialDisposable(),
    execute: () -> T,
  ): T {
    val previous = callScope.get()
    callScope.set(LookupScope(System.nanoTime() + MILLISECONDS.toNanos(timeoutMillis), pendingLookup))
    try {
      return execute()
    } finally {
      if (previous == null) callScope.remove() else callScope.set(previous)
    }
  }

  // Synchronous OkHttp lookups run on the call thread. Keep the DNS instance stable for connection reuse.
  private val callScope = ThreadLocal<LookupScope>()

  private data class LookupScope(val deadline: Long, val pendingLookup: SerialDisposable)

  private fun remainingNanos(deadline: Long): Long {
    val remaining = deadline - System.nanoTime()
    if (remaining <= 0) throw timeout()
    return remaining
  }

  private fun timeout() = InterruptedIOException("Artifact DNS lookup timed out")

  private fun cancelled() = InterruptedIOException("Artifact DNS lookup cancelled")
}

// Leave room for fresh lookups when a full batch of stalled resolvers ignores interruption.
private val artifactDnsExecutor = ThreadPoolExecutor(
  0, ARTIFACT_DOWNLOAD_LIMIT * 2, 60, SECONDS, SynchronousQueue(),
) { task -> Thread(task, "CircleCI-artifact-dns").apply { isDaemon = true } }
