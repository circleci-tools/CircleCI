package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.observers.TestObserver
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

object AsyncRequestPreparationSpec : Spek({
  test("a burst of rejected subscriptions uses five workers and backpressures the caller without queuing") {
    MockWebServer().use { server ->
      server.start()
      val api = CircleCIAPIClient.async("token", server.url("/api/").toString(), maxPendingCalls = 0)
      val names = GatedNames()
      val active = List(5) { api.clientV2().getOrgSummaryData("org", projectNames = names).test() }
      val release = CountDownLatch(1)
      val started = CountDownLatch(6)
      val threads = ConcurrentHashMap.newKeySet<Thread>()
      val submitted = AtomicInteger()
      val caller = Executors.newSingleThreadExecutor()
      try {
        assertTrue(names.started.await(5, SECONDS))
        val subscriber = caller.submit<Thread> { Thread.currentThread() }.get(5, SECONDS)
        val batch = caller.submit<List<TestObserver<*>>> {
          val observable = api.clientV2().getMe()
          @Suppress("DEPRECATION")
          val completable = api.client1_1().addHerokuKey("key")
          List(100) { index ->
            submitted.incrementAndGet()
            val rejected = if (index % 2 == 0) observable.ignoreElements() else completable
            rejected.doOnError {
              threads.add(Thread.currentThread())
              started.countDown()
              check(release.await(15, SECONDS))
            }.test()
          }
        }
        assertTrue(started.await(5, SECONDS))
        assertTrue(subscriber in threads)
        assertEquals(6, threads.size)
        assertEquals(6, submitted.get())
        release.countDown()
        batch.get(5, SECONDS).forEach {
          it.awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
        }
        assertEquals(0, server.requestCount)
      } finally {
        release.countDown()
        active.forEach { it.dispose() }
        names.release.countDown()
        caller.shutdownNow()
      }
    }
  }

  listOf(0, 1).forEach { limit ->
    test("bounds query preparation with $limit pending subscriptions and reuses disposed slots") {
      MockWebServer().use { server ->
        server.start()
        repeat(5 + limit) { server.enqueue(MockResponse(code = 500)) }
        val api = CircleCIAPIClient.async("token", server.url("/api/").toString(), maxPendingCalls = limit)
        val client = api.clientV2()
        val subscriptions = CompositeDisposable()
        val names = GatedNames()
        fun subscribe() = client.getOrgSummaryData("org", projectNames = names).test().also(subscriptions::add)

        try {
          val active = List(5) { subscribe() }
          assertTrue(names.started.await(5, SECONDS))
          val queued = List(limit) { subscribe() }
          repeat(10) {
            subscribe().awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
          }
          queued.forEach {
            it.assertEmpty()
            it.dispose()
          }
          val replacements = List(limit) { subscribe() }
          @Suppress("DEPRECATION")
          api.client1_1().addHerokuKey("key").test().also(subscriptions::add)
            .awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
          assertEquals(5, names.reads.get())
          assertEquals(0, server.requestCount)

          names.release.countDown()
          (active + replacements).forEach {
            it.awaitDone(5, SECONDS).assertFailure(HttpException::class.java)
          }
          queued.forEach { it.assertEmpty() }
          assertEquals(5 + limit, names.reads.get())
          assertEquals(5 + limit, server.requestCount)
        } finally {
          names.release.countDown()
          subscriptions.dispose()
        }
      }
    }
  }
})

private class GatedNames : AbstractList<String>() {
  override val size = 1
  val started = CountDownLatch(5)
  val release = CountDownLatch(1)
  val reads = AtomicInteger()

  override fun get(index: Int): String {
    reads.incrementAndGet()
    started.countDown()
    check(release.await(15, SECONDS))
    return "project"
  }
}
