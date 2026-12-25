package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe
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
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

object AsyncRequestPreparationSpec : Spek({
  test("disposing active preparations interrupts all readers and admits a new request without queuing") {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse(code = 500))
      val client = CircleCIAPIClient.async("token", server.url("/api/").toString(), maxPendingCalls = 0).clientV2()
      val names = GatedNames()
      val active = List(5) { client.getOrgSummaryData("org", projectNames = names).test() }

      try {
        assertTrue(names.started.await(5, SECONDS))
        active.forEach { it.dispose() }
        assertTrue(names.interrupted.await(5, SECONDS))

        // Readers observe interruption before their workers return the preparation slots.
        client.getMe().retry { it is AsyncCallOverloadException }
          .test().awaitDone(5, SECONDS).assertFailure(HttpException::class.java)
        assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
        assertEquals(1, server.requestCount)
        active.forEach { it.assertEmpty() }
      } finally {
        active.forEach { it.dispose() }
        names.release.countDown()
      }
    }
  }

  test("five HTTP overload handlers can block on retries and the client recovers") {
    MockWebServer().use { server ->
      server.start()
      val client = CircleCIAPIClient.async("token", server.url("/api/").toString(), maxPendingCalls = 0).clientV2()
      val active = List(5) { client.getMe().test() }
      val handlers = CountDownLatch(5)
      val names = GatedNames()
      val response = MockResponse(body = """{"id":"user-id","login":"octocat","name":"Octocat"}""")
      try {
        repeat(5) { assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target) }
        val rejected = List(5) {
          client.getMe().doOnError {
            handlers.countDown()
            check(handlers.await(5, SECONDS))
            client.getOrgSummaryData("org", projectNames = names).test()
              .awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
          }.test()
        }
        assertTrue(names.started.await(5, SECONDS))
        names.release.countDown()
        rejected.forEach {
          it.awaitDone(6, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
        }
        assertEquals(5, server.requestCount)

        repeat(6) { server.enqueue(response) }
        active.forEach { it.awaitDone(5, SECONDS).assertComplete().assertNoErrors() }
        client.getMe().test().awaitDone(5, SECONDS).assertValue { it.login == "octocat" }.assertComplete()
        assertEquals(6, server.requestCount)
      } finally {
        names.release.countDown()
        active.forEach { it.dispose() }
        repeat(5) { server.enqueue(MockResponse(code = 500)) }
      }
    }
  }

  test("a full notification pool rejects a Completable before preparation starts") {
    val notifications = ResultNotifications("test")
    val preparation = AsyncRequestPreparation(maxPendingCalls = 0, notifications = notifications)
    val subscriptions = CompositeDisposable()
    try {
      repeat(NOTIFICATION_CAPACITY) {
        subscriptions.add(notifications.reserve { Maybe.never<Unit>() }.test().assertEmpty())
      }
      preparation.prepare(Completable.fromAction { error("Unexpected preparation") })
        .test().assertFailure(RejectedExecutionException::class.java)
    } finally {
      subscriptions.dispose()
    }
  }

  test("an interruption without cancellation reaches the subscriber") {
    val preparation = AsyncRequestPreparation(maxPendingCalls = 0)
    val interruption = InterruptedException()
    preparation.prepare(Completable.error(interruption))
      .test().awaitDone(5, SECONDS).assertError(interruption)
  }

  test("interrupted preparations retain their slots until they exit") {
    val preparation = AsyncRequestPreparation(maxPendingCalls = 1)
    val names = GatedNames()
    val blocking = preparation.prepare(Completable.fromAction {
      try {
        names[0]
      } catch (_: InterruptedException) {
        check(names.release.await(15, SECONDS))
      }
    })
    val active = List(5) { blocking.test() }
    try {
      assertTrue(names.started.await(5, SECONDS))
      active.forEach { it.dispose() }
      assertTrue(names.interrupted.await(5, SECONDS))

      val replacement = preparation.prepare(Completable.complete())
      val queued = replacement.test()
      replacement.test().awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
      queued.assertEmpty()
      names.release.countDown()
      queued.awaitDone(5, SECONDS).assertResult()
    } finally {
      names.release.countDown()
      active.forEach { it.dispose() }
    }
  }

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
  val interrupted = CountDownLatch(5)
  val release = CountDownLatch(1)
  val reads = AtomicInteger()

  override fun get(index: Int): String {
    reads.incrementAndGet()
    started.countDown()
    try {
      check(release.await(15, SECONDS))
    } catch (error: InterruptedException) {
      interrupted.countDown()
      throw error
    }
    return "project"
  }
}
