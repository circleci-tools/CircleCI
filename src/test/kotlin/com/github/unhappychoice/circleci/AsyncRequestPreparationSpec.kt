package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.disposables.CompositeDisposable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

object AsyncRequestPreparationSpec : Spek({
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
