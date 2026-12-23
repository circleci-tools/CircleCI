package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.SerialDisposable
import okhttp3.Dns
import java.net.InetAddress
import java.util.concurrent.Executor

internal class DeadlineDns(
  private val delegate: Dns,
  private val executor: Executor,
  private val description: String = "DNS",
) : Dns {
  override fun lookup(hostname: String): List<InetAddress> {
    val deadline = checkNotNull(callScope.get())
    return deadline.run(executor, "$description lookup", "$description resolver is busy") {
      delegate.lookup(hostname)
    }
  }

  fun <T> withTimeout(
    timeoutMillis: Long,
    pendingLookup: SerialDisposable = SerialDisposable(),
    execute: (CallDeadline) -> T,
  ): T {
    val previous = callScope.get()
    val deadline = CallDeadline(timeoutMillis, pendingLookup)
    callScope.set(deadline)
    try {
      return execute(deadline)
    } finally {
      if (previous == null) callScope.remove() else callScope.set(previous)
    }
  }

  // OkHttp lookups run on the call thread. Keep the DNS instance stable for connection reuse.
  private val callScope = ThreadLocal<CallDeadline>()
}
