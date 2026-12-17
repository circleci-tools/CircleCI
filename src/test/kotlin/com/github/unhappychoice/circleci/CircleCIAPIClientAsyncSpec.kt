package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.DeleteSshKeyRequest
import com.github.unhappychoice.circleci.v2.response.User
import com.github.unhappychoice.circleci.v2.response.Workflow
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.reactivex.rxjava3.core.BackpressureStrategy
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.functions.Cancellable
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.internal.disposables.CancellableDisposable
import io.reactivex.rxjava3.internal.observers.LambdaObserver
import io.reactivex.rxjava3.observers.TestObserver
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import io.reactivex.rxjava3.subjects.SingleSubject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

@Suppress("DEPRECATION")
object CircleCIAPIClientAsyncSpec : Spek({
  test("the public constructor and async factory preserve the token and create clients for every API version") {
    listOf(CircleCIAPIClient.async("test-token"), CircleCIAPIClient("test-token")).forEach {
      assertEquals("test-token", it.token)
      assertTrue(CircleCIAPIClientV1::class.java.isInstance(it.client()))
      assertTrue(CircleCIAPIClientV1_1::class.java.isInstance(it.client1_1()))
      assertTrue(CircleCIAPIClientV2::class.java.isInstance(it.clientV2()))
    }
  }

  test("the synchronous constructor delivers the response on the subscribing thread before returning") {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/api/v2/me") { exchange -> exchange.use { it.respondWithUser() } }

    try {
      server.start()
      val client = CircleCIAPIClient("test-token", server.baseUrl()).clientV2()
      val subscribingThread = Thread.currentThread()
      client.getMe()
        .doOnNext { assertSame(subscribingThread, Thread.currentThread()) }
        .test()
        .assertResult(User("user-id", "octocat", "Octocat"))
    } finally {
      server.stop(0)
    }
  }

  test("subscribe returns while the server is withholding the response") {
    val requestReceived = CountDownLatch(1)
    val releaseResponse = CountDownLatch(1)
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val subscriber = TestObserver<User>()
    val subscribingThread = Executors.newSingleThreadExecutor()

    server.createContext("/api/v2/me") { exchange ->
      exchange.use {
        requestReceived.countDown()
        releaseResponse.await()
        it.respondWithUser()
      }
    }

    try {
      server.start()
      val client = CircleCIAPIClient.async("test-token", server.baseUrl()).clientV2()
      val subscription = subscribingThread.submit { client.getMe().subscribe(subscriber) }

      assertTrue(requestReceived.await(5, SECONDS), "The server should receive the request")
      subscription.get(5, SECONDS)
      subscriber.assertNoValues().assertNotComplete().assertNoErrors()

      releaseResponse.countDown()
      assertTrue(subscriber.await(5, SECONDS), "The subscriber should receive the response")
      subscriber.assertResult(User("user-id", "octocat", "Octocat"))
    } finally {
      releaseResponse.countDown()
      subscriber.dispose()
      server.stop(0)
      subscribingThread.shutdownNow()
    }
  }

  test("disposing an API call during DNS lookup frees its dispatcher slot") {
    val lookupStarted = CountDownLatch(1)
    val releaseLookup = CompletableFuture<Unit>()
    val loopback = InetAddress.getByName("127.0.0.1")
    val transport = OkHttpClient.Builder()
      .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 1 })
      .dns(Dns { host ->
        if (host == "blocked.example") {
          lookupStarted.countDown()
          releaseLookup.join()
        }
        listOf(loopback)
      })
      .proxy(Proxy.NO_PROXY)
      .build()
    val subscriptions = CompositeDisposable()
    MockWebServer().use { server ->
      server.enqueue(MockResponse(body = USER_JSON))
      server.start(loopback, 0)
      val baseUrl = server.url("/api/v2/")
      val blockedUrl = baseUrl.newBuilder().host("blocked.example").build()
      val liveUrl = baseUrl.newBuilder().host("live.example").build()
      val client = CircleCIAPIClient.async("test-token", baseUrl.toString(), transport)
      try {
        val first = client.clientV2(blockedUrl.toString()).getMe().test().also(subscriptions::add)
        assertTrue(lookupStarted.await(5, SECONDS))
        first.dispose()

        val second = client.clientV2(liveUrl.toString()).getMe().test().also(subscriptions::add)
        second.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
        first.assertEmpty()
      } finally {
        subscriptions.dispose()
        releaseLookup.complete(Unit)
      }
    }
  }

  test("disposing bursts of queued API calls leaves the next slot available for a live request") {
    val releaseFirst = CountDownLatch(1)
    val releaseOthers = CountDownLatch(1)
    val canceledInFlight = CountDownLatch(1)
    val startedCalls = AtomicInteger()
    val transport = OkHttpClient.Builder().eventListener(object : EventListener() {
      override fun callStart(call: Call) {
        startedCalls.incrementAndGet()
      }

      override fun canceled(call: Call) {
        if (call.request().url.encodedPath == "/api/v2/pipeline/other/workflow") canceledInFlight.countDown()
      }
    }).build()
    val subscriptions = CompositeDisposable()
    MockWebServer().use { server ->
      server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val release = when (request.target) {
            "/api/v2/pipeline/first/workflow" -> releaseFirst
            "/api/v2/pipeline/other/workflow" -> releaseOthers
            else -> return MockResponse(body = USER_JSON)
          }
          release.await(10, SECONDS)
          return MockResponse(body = """{"items":[],"next_page_token":null}""")
        }
      }
      server.start()
      val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV2()
      val dispatcher = transport.dispatcher
      try {
        val first = client.getPipelineWorkflows("first").test().also(subscriptions::add)
        assertEquals("/api/v2/pipeline/first/workflow", server.takeRequest(5, SECONDS)?.target)
        val others = List(dispatcher.maxRequestsPerHost - 1) {
          client.getPipelineWorkflows("other").test().also(subscriptions::add)
        }
        others.forEach {
          assertEquals("/api/v2/pipeline/other/workflow", server.takeRequest(5, SECONDS)?.target)
        }

        repeat(3) {
          val burst = List(20) { client.getMe().test().also(subscriptions::add) }
          burst.forEach { it.dispose() }
          burst.forEach { it.assertEmpty() }
          assertEquals(dispatcher.maxRequestsPerHost, dispatcher.runningCallsCount())
          assertTrue(dispatcher.queuedCalls().isEmpty())
        }

        val live = client.getMe().test().also(subscriptions::add)
        live.assertEmpty()
        releaseFirst.countDown()
        first.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
        assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
        live.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
        assertEquals(dispatcher.maxRequestsPerHost + 1, startedCalls.get())

        others.first().dispose()
        assertTrue(canceledInFlight.await(5, SECONDS))
        others.first().assertEmpty()
      } finally {
        releaseFirst.countDown()
        releaseOthers.countDown()
        subscriptions.dispose()
      }
    }
  }

  test("a full async backlog rejects excess calls and reuses canceled slots in arrival order") {
    withSerialIo { io ->
      val release = CountDownLatch(1)
      val subscriptions = CompositeDisposable()
      val transport = OkHttpClient.Builder()
        .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 })
        .build()
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.target == "/api/v2/me") {
              release.await(15, SECONDS)
              return MockResponse(body = USER_JSON)
            }
            return MockResponse(body = """{"items":[],"next_page_token":null}""")
          }
        }
        server.start()
        val client = CircleCIAPIClient.async(
          "test-token", server.url("/api/").toString(), transport, maxPendingCalls = 2,
        ).clientV2()
        fun subscribe(id: String) = client.getPipelineWorkflows(id).test().also(subscriptions::add)
        fun assertStarted(path: String) {
          assertEquals("/api/v2/$path", server.takeRequest(5, SECONDS)?.target)
        }
        try {
          val active = client.getMe().test().also(subscriptions::add)
          assertStarted("me")

          val canceled = subscribe("canceled")
          val next = subscribe("next")
          awaitIo(io)
          repeat(5) {
            client.getMe().test().also(subscriptions::add)
              .awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
          }
          canceled.assertEmpty()
          next.assertEmpty()
          assertEquals(1, server.requestCount)

          canceled.dispose()
          awaitIo(io)
          val replacement = subscribe("replacement")
          awaitIo(io)
          replacement.assertEmpty()
          subscribe("excess").awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)

          release.countDown()
          assertStarted("pipeline/next/workflow")
          assertStarted("pipeline/replacement/workflow")
          active.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
          next.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          replacement.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          canceled.assertEmpty()
          assertEquals(3, server.requestCount)
        } finally {
          release.countDown()
          subscriptions.dispose()
          awaitIo(io)
        }
      }
    }
  }

  test("calls awaiting HTTP admission do not reserve notification workers") {
    withSerialIo { io ->
      val dedicatedWorkers = AtomicInteger()
      RxJavaPlugins.setIoSchedulerHandler {
        object : Scheduler() {
          override fun createWorker(): Worker {
            dedicatedWorkers.incrementAndGet()
            return io.createWorker()
          }

          override fun scheduleDirect(run: Runnable, delay: Long, unit: TimeUnit): Disposable =
            io.scheduleDirect(run, delay, unit)
        }
      }

      val releaseResponse = CountDownLatch(1)
      val subscriptions = CompositeDisposable()
      val transport = OkHttpClient.Builder()
        .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 })
        .build()
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            releaseResponse.await()
            return MockResponse(body = USER_JSON)
          }
        }
        server.start()
        val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV2()
        try {
          val active = client.getMe().test().also(subscriptions::add)
          assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
          val queued = List(20) { client.getMe().test().also(subscriptions::add) }
          awaitIo(io)

          assertEquals(1, transport.dispatcher.runningCallsCount())
          assertEquals(1, server.requestCount)
          assertEquals(0, dedicatedWorkers.get())
          active.assertEmpty()
          queued.forEach { it.assertEmpty() }

          releaseResponse.countDown()
          (listOf(active) + queued).forEach {
            it.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
          }
        } finally {
          releaseResponse.countDown()
          subscriptions.dispose()
          awaitIo(io)
        }
      }
    }
  }

  test("the default dispatcher resumes queued calls on completion without polling") {
    withSerialIo { io ->
      val retryClock = TestScheduler()
      val delayedChecks = AtomicInteger()
      RxJavaPlugins.setIoSchedulerHandler {
        object : Scheduler() {
          override fun createWorker(): Worker = io.createWorker()

          override fun scheduleDirect(run: Runnable, delay: Long, unit: TimeUnit): Disposable {
            if (delay <= 0) return io.scheduleDirect(run, delay, unit)
            delayedChecks.incrementAndGet()
            return retryClock.scheduleDirect(run, delay, unit)
          }
        }
      }

      val releaseFirst = CountDownLatch(1)
      val releaseOthers = CountDownLatch(1)
      val subscriptions = CompositeDisposable()
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse = when (request.target) {
            "/api/v2/pipeline/first/workflow", "/api/v2/pipeline/other/workflow" -> {
              val release = if (request.target == "/api/v2/pipeline/first/workflow") releaseFirst else releaseOthers
              release.await(10, SECONDS)
              MockResponse(body = """{"items":[],"next_page_token":null}""")
            }
            else -> MockResponse(body = USER_JSON)
          }
        }
        server.start()
        val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV2()
        try {
          client.getPipelineWorkflows("first").test().also(subscriptions::add)
          assertEquals("/api/v2/pipeline/first/workflow", server.takeRequest(5, SECONDS)?.target)
          val hostLimit = okhttp3.Dispatcher().maxRequestsPerHost
          repeat(hostLimit - 1) {
            client.getPipelineWorkflows("other").test().also(subscriptions::add)
            assertEquals("/api/v2/pipeline/other/workflow", server.takeRequest(5, SECONDS)?.target)
          }

          val canceled = client.getPipelineWorkflows("canceled").test().also(subscriptions::add)
          val live = client.getMe().test().also(subscriptions::add)
          awaitIo(io)
          canceled.dispose()
          awaitIo(io)
          retryClock.advanceTimeBy(1, SECONDS)
          assertEquals(0, delayedChecks.get())
          assertEquals(hostLimit, server.requestCount)
          live.assertEmpty()

          releaseFirst.countDown()
          assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
          live.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
          canceled.assertEmpty()
          assertEquals(hostLimit + 1, server.requestCount)
        } finally {
          releaseFirst.countDown()
          releaseOthers.countDown()
          subscriptions.dispose()
          awaitIo(io)
        }
      }
    }
  }

  test("queued API calls advance while computation workers are occupied") {
    val availableProcessors = Runtime.getRuntime().availableProcessors()
    val workerCount = Integer.getInteger("rx3.computation-threads", availableProcessors)
      .takeIf { it in 1..availableProcessors } ?: availableProcessors
    val workersStarted = CountDownLatch(workerCount)
    val releaseWorkers = CountDownLatch(1)
    val releaseResponse = CountDownLatch(1)
    val subscriptions = CompositeDisposable()
    val transport = OkHttpClient.Builder()
      .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 })
      .build()

    MockWebServer().use { server ->
      server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          releaseResponse.await()
          return MockResponse(body = USER_JSON)
        }
      }
      server.start()
      val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport)
      val client = api.clientV2()
      try {
        repeat(workerCount) {
          subscriptions.add(Schedulers.computation().scheduleDirect {
            workersStarted.countDown()
            releaseWorkers.await()
          })
        }
        assertTrue(workersStarted.await(5, SECONDS), "All computation workers should be occupied")

        val active = client.getMe().test().also(subscriptions::add)
        assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
        // Enqueue synchronously to establish a pending retry before releasing the response.
        val canceled = api.retrofitV2(server.url("/api/v2/").toString()).callFactory()
          .newCall(Request.Builder().url(server.url("/api/v2/canceled")).build())
        val canceledFailure = CompletableFuture<IOException>()
        canceled.enqueue(object : Callback {
          override fun onFailure(call: Call, e: IOException) {
            canceledFailure.complete(e)
          }

          override fun onResponse(call: Call, response: Response) {
            response.close()
            canceledFailure.completeExceptionally(AssertionError("Canceled call received a response"))
          }
        })
        canceled.cancel()
        assertEquals("Canceled", canceledFailure.get(5, SECONDS).message)

        val queued = client.getMe().test().also(subscriptions::add)
        queued.assertEmpty()
        assertTrue(transport.dispatcher.queuedCalls().isEmpty())

        releaseResponse.countDown()
        assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
        queued.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
        active.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
        assertEquals(2, server.requestCount)
      } finally {
        releaseWorkers.countDown()
        releaseResponse.countDown()
        subscriptions.dispose()
      }
    }
  }

  test("an accepted independent lookup keeps its pending slot while expiry is resolved") {
    withSerialIo { io ->
      val release = Semaphore(0)
      val checking = CountDownLatch(1)
      val decision = SingleSubject.create<Boolean>()
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.target != "/api/v2/me") return MockResponse(body = """{"id":"same","status":"success"}""")
            release.tryAcquire(10, SECONDS)
            return MockResponse(body = USER_JSON)
          }
        }
        server.start()
        val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), maxPendingCalls = 1)
        api.okHttpV2.dispatcher.maxRequests = 1
        val client = api.clientV2()
        val stopped = AtomicBoolean()
        val condition = PollStopCondition(stopped::get, "same") {
          decision.doOnSubscribe { checking.countDown() }
        }
        try {
          val first = client.getMe().test()
          assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
          val independent = withPollStopCondition(condition) { client.getWorkflowById("same").test() }
          awaitIo(io)
          stopped.set(true)
          release.release()
          assertTrue(checking.await(5, SECONDS))
          val second = client.getMe().test()
          assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
          val excess = client.getMe().test()
          awaitIo(io)
          decision.onSuccess(false)
          release.release()
          independent.awaitDone(5, SECONDS).assertValue { it.id == "same" }.assertComplete().assertNoErrors()
          excess.awaitDone(5, SECONDS).assertFailure(AsyncCallOverloadException::class.java)
          listOf(first, second).forEach { it.awaitDone(5, SECONDS).assertComplete().assertNoErrors() }
          assertEquals(3, server.requestCount)
        } finally {
          release.release(3)
        }
      }
    }
  }

  test("an independent async lookup forwards HTTP errors despite another workflow's expired deadline") {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse(code = 404))
      val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV2()
      val result = withPollStopCondition(PollStopCondition({ true }, "expired")) {
        client.getWorkflowById("missing").test()
      }
      result.awaitDone(5, SECONDS).assertFailure(HttpException::class.java)
        .assertError { (it as HttpException).code() == 404 }
      assertEquals("/api/v2/workflow/missing", server.takeRequest(5, SECONDS)?.target)
    }
  }

  fun assertIndependentWorkflow(
    subscriptionScheduler: Scheduler? = null,
    lateSubscription: TestScheduler? = null,
    delayTimeout: Boolean = false,
    beforeCleanup: (TestObserver<Workflow>) -> Unit = {},
    decorate: (Observable<Workflow>) -> Observable<Workflow> = { it },
    afterUnsubscribeOn: (Observable<Workflow>) -> Observable<Workflow> = { it },
    subscribe: (Observable<Workflow>, Observer<Workflow>) -> Observable<Workflow> = { lookup, independent ->
      lookup.subscribe(independent)
      lookup
    },
    forward: (Observable<Workflow>) -> Observable<Workflow>
  ) {
    withSerialIo { io ->
      val releaseResponse = CountDownLatch(1)
      val subscriptions = CompositeDisposable()
      val userPath = "/api/v2/me"
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            releaseResponse.await(10, SECONDS)
            if (request.target == "/api/v2/workflow/independent") {
              return MockResponse(body = """{"id":"independent","status":"success"}""")
            }
            return MockResponse(body = USER_JSON)
          }
        }
        server.start()
        val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString())
        api.okHttpV2.dispatcher.maxRequests = 1
        val delegate = api.clientV2()
        val eager = TestObserver<User>()
        val deferred = TestObserver<User>()
        val independentWorkflow = TestObserver<Workflow>()
        val untaggedResponse = CompletableFuture<Int>()
        val untaggedPath = "/api/v2/untagged"
        val request = Request.Builder().url(server.url(untaggedPath)).build()
        val callFactory = api.retrofitV2(server.url("/api/v2/").toString()).callFactory()
        var untaggedCall: Call? = null
        val cancellation = TestScheduler()
        val decorated = object : CircleCIAPIClientV2 by delegate {
          override fun getWorkflowById(workflowId: String) = decorate(Observable.defer {
            delegate.getMe().subscribe(deferred)
            val lookup = subscribe(delegate.getWorkflowById(workflowId), independentWorkflow)
            val call = callFactory.newCall(request).also { untaggedCall = it }
            call.enqueue(object : Callback {
              override fun onFailure(call: Call, e: IOException) {
                untaggedResponse.completeExceptionally(e)
              }

              override fun onResponse(call: Call, response: Response) {
                response.use { untaggedResponse.complete(it.code) }
              }
            })
            forward(lookup)
          }).unsubscribeOn(cancellation).let(afterUnsubscribeOn).also { delegate.getMe().subscribe(eager) }
        }

        try {
          val held = delegate.getMe().test().also(subscriptions::add)
          assertEquals(userPath, server.takeRequest(5, SECONDS)?.target)
          val timer = TestScheduler()
          val clock = if (delayTimeout) TestScheduler() else timer
          val wait = decorated.waitForWorkflow(
            "independent", 1.seconds, 1.seconds, Schedulers.trampoline(), timer,
            nanoTime = { clock.now(TimeUnit.NANOSECONDS) }
          ).test().also(subscriptions::add)
          subscriptionScheduler?.let(::awaitIo)
          val afterPoll = delegate.getMe().subscribeOn(lateSubscription ?: Schedulers.trampoline()).test().also(subscriptions::add)
          awaitIo(io)
          wait.assertEmpty()
          eager.assertEmpty()
          deferred.assertEmpty()

          clock.advanceTimeBy(1, SECONDS)
          if (delayTimeout) wait.assertEmpty() else wait.assertFailure(TimeoutException::class.java)
          lateSubscription?.let {
            it.triggerActions()
            awaitIo(io)
          }
          // Release capacity while disposal of the queued lookup is still scheduled.
          releaseResponse.countDown()

          afterPoll.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          awaitIo(io)
          // Drain any calls re-admitted on expiry before allowing scheduled disposal.
          delegate.getMe().test().awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          beforeCleanup(independentWorkflow)
          cancellation.triggerActions()
          val expectedPaths = listOf(userPath, userPath, userPath, userPath, "/api/v2/workflow/independent", untaggedPath)
          val receivedPaths = List(expectedPaths.size) { server.takeRequest(5, SECONDS)?.target }
          assertEquals(expectedPaths.groupingBy { it }.eachCount(), receivedPaths.groupingBy { it }.eachCount())
          listOf(eager, deferred, afterPoll, held).forEach { independent ->
            independent.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
          }
          independentWorkflow.awaitDone(5, SECONDS).assertValue { it.id == "independent" }.assertComplete().assertNoErrors()
          assertEquals(200, untaggedResponse.get(5, SECONDS))
          awaitIo(io)
          assertEquals(expectedPaths.size + 1, server.requestCount)
          timer.advanceTimeTo(1, SECONDS)
          wait.assertFailure(TimeoutException::class.java)
        } finally {
          releaseResponse.countDown()
          eager.dispose()
          deferred.dispose()
          independentWorkflow.dispose()
          untaggedCall?.cancel()
          subscriptions.dispose()
          cancellation.triggerActions()
        }
      }
    }
  }

  test("a queued workflow deadline leaves an independent same-ID decorator subscription eligible") {
    assertIndependentWorkflow { it }
  }

  test("only the unsubscribeOn scheduler runs the decorator cleanup after expiry") {
    val disposed = CompletableFuture<Thread>()
    assertIndependentWorkflow(
      beforeCleanup = { independent ->
        independent.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
        assertFalse(disposed.isDone)
      },
      decorate = { source -> source.doOnDispose { disposed.complete(Thread.currentThread()) } }
    ) { it.retry(1) }
    assertSame(Thread.currentThread(), disposed.get(5, SECONDS))
  }

  fun assertIndependentCreateWorkflow(
    wrap: (Disposable) -> Disposable = { it },
    forward: (Observable<Workflow>) -> Observable<Workflow>
  ) {
    assertIndependentWorkflow(
      beforeCleanup = { independent ->
        independent.awaitDone(5, SECONDS).assertValue { it.id == "independent" }.assertComplete().assertNoErrors()
      },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          lookup.subscribe(independent)
          val forwarded = forward(lookup).subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
          emitter.setDisposable(wrap(forwarded))
        }
      }
    ) { it }
  }

  test("a same-ID subscription inside create completes before unsubscribeOn runs") {
    assertIndependentCreateWorkflow { it }
  }

  test("an independent same-ID lookup completes before unsubscribeOn disposes the composite") {
    assertIndependentCreateWorkflow(wrap = { CompositeDisposable(it) }) { it }
  }

  test("a mapped lookup inside create lets the independent same-ID subscription complete before unsubscribeOn runs") {
    assertIndependentCreateWorkflow { lookup -> lookup.map { it } }
  }

  fun assertIndependentCancellableWorkflow(afterUnsubscribeOn: (Observable<Workflow>) -> Observable<Workflow>) {
    assertIndependentWorkflow(
      beforeCleanup = { independent ->
        independent.awaitDone(5, SECONDS).assertValue { it.id == "independent" }.assertComplete().assertNoErrors()
      },
      afterUnsubscribeOn = afterUnsubscribeOn,
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          lookup.subscribe(independent)
          val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
          emitter.setCancellable(forwarded::dispose)
        }
      }
    ) { it }
  }

  test("a same-ID subscription inside create completes before setCancellable cleanup runs") {
    assertIndependentCancellableWorkflow { it }
  }

  test("subscribeOn after unsubscribeOn lets only the independent same-ID lookup inside create reach the server") {
    assertIndependentCancellableWorkflow { it.subscribeOn(Schedulers.trampoline()) }
  }

  test("expiry cancels only the forwarded same-ID lookup within a retry attempt") {
    assertIndependentCancellableWorkflow { it.retry(1) }
  }

  test("retry ignores the previous emitter's forwarded subscription when checking cleanup") {
    assertIndependentWorkflow(
      beforeCleanup = { it.assertEmpty() },
      subscribe = { lookup, independent ->
        var firstAttempt = true
        Observable.create<Workflow> { emitter ->
          if (firstAttempt) {
            firstAttempt = false
            emitter.setDisposable(lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete))
            emitter.onError(IOException("Retry the workflow lookup"))
          } else {
            lookup.subscribe(independent)
            emitter.setCancellable {}
          }
        }.retry(1)
      }
    ) { it }
  }

  test("a bound cancellable identifies the forwarded lookup through a serialized emitter") {
    assertIndependentWorkflow(
      beforeCleanup = { it.awaitDone(5, SECONDS).assertComplete().assertNoErrors() },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          lookup.subscribe(independent)
          val serialized = emitter.serialize()
          val forwarded = lookup.subscribe(serialized::onNext, serialized::onError, serialized::onComplete)
          emitter.setCancellable(forwarded::dispose)
        }
      }
    ) { it }
  }

  fun assertCancellableWorkflow(afterUnsubscribeOn: (Observable<Workflow>) -> Observable<Workflow>) {
    assertIndependentWorkflow(afterUnsubscribeOn = afterUnsubscribeOn) { lookup ->
      Observable.create { emitter ->
        val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
        emitter.setCancellable(forwarded::dispose)
      }
    }
  }

  fun assertScheduledCleanup(cleanup: (Disposable) -> Cancellable) {
    val disposed = CompletableFuture<Thread>()
    assertIndependentWorkflow(
      beforeCleanup = { independent ->
        independent.awaitDone(5, SECONDS).assertValue { it.id == "independent" }.assertComplete().assertNoErrors()
        assertFalse(disposed.isDone)
      },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          lookup.subscribe(independent)
          val forwarded = lookup.doOnDispose { disposed.complete(Thread.currentThread()) }
            .subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
          emitter.setCancellable(cleanup(forwarded))
        }
      }
    ) { it }
    assertSame(Thread.currentThread(), disposed.get(5, SECONDS))
  }

  fun assertIndependentEmitterLogging(cleanup: (Disposable) -> Cancellable) {
    val states = mutableListOf<Boolean>()
    assertIndependentWorkflow(
      beforeCleanup = { independent ->
        independent.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
        assertEquals(listOf(false, false), states)
      },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
          independent.onSubscribe(lookup.subscribe(
            {
              states.add(emitter.isDisposed)
              independent.onNext(it)
            },
            {
              states.add(emitter.isDisposed)
              independent.onError(it)
            },
            {
              states.add(emitter.isDisposed)
              independent.onComplete()
            }
          ))
          emitter.setCancellable(cleanup(forwarded))
        }
      }
    ) { it }
  }

  test("logging emitter state in every callback leaves the bound cancellable's lookup as the poll") {
    assertIndependentEmitterLogging { Cancellable(it::dispose) }
  }

  test("logging emitter state in every callback leaves the custom cancellable's lookup as the poll") {
    assertIndependentEmitterLogging { forwarded ->
      object : Cancellable {
        override fun cancel() = forwarded.dispose()
      }
    }
  }

  test("callbacks capturing only the emitter for logging cannot replace the custom cancellable's lookup") {
    assertIndependentWorkflow(
      beforeCleanup = { it.awaitDone(5, SECONDS).assertComplete().assertNoErrors() },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
          independent.onSubscribe(lookup.doOnNext(independent::onNext)
            .doOnError(independent::onError)
            .doOnComplete(independent::onComplete)
            .subscribe(
              { println(emitter.isDisposed) },
              { println(emitter.isDisposed) },
              { println(emitter.isDisposed) }
            ))
          emitter.setCancellable(object : Cancellable {
            override fun cancel() = forwarded.dispose()
          })
        }
      }
    ) { it }
  }

  test("an independent lookup completes before custom cancellable cleanup") {
    assertScheduledCleanup { forwarded ->
      object : Cancellable {
        override fun cancel() = forwarded.dispose()
      }
    }
  }

  fun assertMonitoredLookup(cleanup: (Disposable, Disposable, CompletableFuture<Boolean>) -> Cancellable) {
    val monitored = CompletableFuture<Boolean>()
    assertIndependentWorkflow(
      beforeCleanup = { it.assertEmpty() },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          val observed = lookup.subscribe(independent::onNext, independent::onError, independent::onComplete)
          independent.onSubscribe(observed)
          val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
          emitter.setCancellable(cleanup(observed, forwarded, monitored))
        }
      }
    ) { it }
    assertFalse(monitored.get(5, SECONDS))
  }

  test("a cancellable monitoring an independent lookup disposes only the serially held poll") {
    assertMonitoredLookup { observed, forwarded, monitored ->
      val poll = SerialDisposable(forwarded)
      Cancellable {
        monitored.complete(observed.isDisposed)
        poll.dispose()
      }
    }
  }

  test("a cancellable monitoring an independent lookup disposes only the poll held in a list") {
    assertMonitoredLookup { observed, forwarded, monitored ->
      val poll = listOf(forwarded)
      Cancellable {
        monitored.complete(observed.isDisposed)
        poll.forEach(Disposable::dispose)
      }
    }
  }

  test("a cancellable monitoring an independent lookup disposes only the action-wrapped poll") {
    assertMonitoredLookup { observed, forwarded, monitored ->
      val poll = Disposable.fromAction {
        monitored.complete(observed.isDisposed)
        forwarded.dispose()
      }
      Cancellable {
        check(!observed.isDisposed)
        poll.dispose()
      }
    }
  }

  test("a static observer on a cancellable does not obscure the forwarded lookup") {
    assertScheduledCleanup(::CancellableWithStaticObserver)
  }

  test("a cancellable with multiple captures disposes both resources on scheduled cleanup") {
    val extra = Disposable.empty()
    assertScheduledCleanup { forwarded ->
      Cancellable {
        forwarded.dispose()
        extra.dispose()
      }
    }
    assertTrue(extra.isDisposed)
  }

  test("an independent lookup completes before composite cancellable cleanup") {
    assertScheduledCleanup { forwarded ->
      val resources: Disposable = CompositeDisposable(forwarded)
      Cancellable(resources::dispose)
    }
  }

  fun assertIndependentAfterCleanup(resource: Disposable) {
    assertIndependentWorkflow(
      beforeCleanup = { it.assertEmpty() },
      subscribe = { lookup, independent ->
        Observable.create { emitter ->
          lookup.subscribe(independent)
          emitter.setDisposable(resource)
        }
      }
    ) { it }
    assertTrue(resource.isDisposed)
  }

  test("a cleared cancellable leaves the independent lookup eligible after scheduled cleanup") {
    assertIndependentAfterCleanup(CancellableDisposable {}.apply { dispose() })
  }

  test("a custom cancellable waits for scheduled cleanup when no lookup forwards signals") {
    val extra = Disposable.empty()
    assertIndependentAfterCleanup(CancellableDisposable(object : Cancellable {
      override fun cancel() = extra.dispose()
    }))
    assertTrue(extra.isDisposed)
  }

  test("a cancellable with multiple resources leaves the independent lookup eligible") {
    val first = Disposable.empty()
    val second = Disposable.empty()
    assertIndependentAfterCleanup(CancellableDisposable {
      first.dispose()
      second.dispose()
    })
    assertTrue(first.isDisposed)
    assertTrue(second.isDisposed)
  }

  test("a cancellable bound to a serial disposable leaves the independent lookup eligible") {
    val resource = SerialDisposable(Disposable.empty())
    assertIndependentAfterCleanup(CancellableDisposable(resource::dispose))
    assertTrue(resource.isDisposed)
  }

  test("a cancellable bound to an unrelated composite leaves the independent lookup eligible") {
    val resources: Disposable = CompositeDisposable()
    assertIndependentAfterCleanup(CancellableDisposable(resources::dispose))
    assertTrue(resources.isDisposed)
  }

  test("an observer without an upstream leaves the independent lookup eligible after scheduled cleanup") {
    assertIndependentAfterCleanup(LambdaObserver<Workflow>({}, {}, {}, {}))
  }

  test("an inner unsubscribeOn keeps disposal on its own scheduler after outer cleanup") {
    val scheduler = TestScheduler()
    val upstream = Disposable.empty()
    val source = Observable.create<Workflow> { it.setDisposable(upstream) }
    assertIndependentAfterCleanup(source.unsubscribeOn(scheduler).subscribe())
    assertFalse(upstream.isDisposed)
    scheduler.triggerActions()
    assertTrue(upstream.isDisposed)
  }

  test("retry after unsubscribeOn waits for setCancellable to dispose the expired lookup") {
    assertCancellableWorkflow { it.retry(1) }
  }

  test("hide after unsubscribeOn waits for setCancellable to dispose the expired lookup") {
    assertCancellableWorkflow { it.hide() }
  }

  test("map after unsubscribeOn waits for setCancellable to dispose the expired lookup") {
    assertCancellableWorkflow { source -> source.map { it } }
  }

  test("filter after unsubscribeOn waits for setCancellable to dispose the expired lookup") {
    assertCancellableWorkflow { it.filter { true } }
  }

  test("doOnNext after unsubscribeOn waits for setCancellable to dispose the expired lookup") {
    assertCancellableWorkflow { it.doOnNext {} }
  }

  test("a forwarding disposable can monitor an independent same-ID subscription without canceling it") {
    assertIndependentWorkflow(subscribe = { lookup, independent ->
      Observable.create { emitter ->
        val monitored = lookup.subscribe(independent::onNext, independent::onError, independent::onComplete)
        independent.onSubscribe(monitored)
        val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
        emitter.setDisposable(object : Disposable by forwarded {
          val observed = monitored
        })
      }
    }) { it }
  }

  test("a serialized emitter forwards the deadline while an independent same-ID lookup completes") {
    assertIndependentWorkflow { lookup ->
      Observable.create { emitter ->
        val serialized = emitter.serialize()
        serialized.setDisposable(lookup.subscribe(serialized::onNext, serialized::onError, serialized::onComplete))
      }
    }
  }

  fun assertDelayedDisposal(wrap: (Observable<Workflow>) -> Observable<Workflow>) {
    val cancellation = TestScheduler()
    try {
      assertIndependentWorkflow(subscribe = { lookup, independent ->
        Observable.create { emitter ->
          val forwarded = wrap(lookup).unsubscribeOn(cancellation)
          emitter.setDisposable(forwarded.subscribe(emitter::onNext, emitter::onError, emitter::onComplete))
          independent.onSubscribe(lookup.subscribe({
            assertTrue(emitter.isDisposed)
            independent.onNext(it)
          }, independent::onError, independent::onComplete))
        }
      }) { it }
    } finally {
      cancellation.triggerActions()
    }
  }

  test("create skips an expired lookup even when unsubscribeOn delays upstream disposal") {
    assertDelayedDisposal { it }
  }

  test("hide before unsubscribeOn skips the expired lookup while the independent lookup completes") {
    assertDelayedDisposal { it.hide() }
  }

  test("map before unsubscribeOn skips the expired lookup while the independent lookup completes") {
    assertDelayedDisposal { it.map { value -> value } }
  }

  test("filter before unsubscribeOn skips the expired lookup while the independent lookup completes") {
    assertDelayedDisposal { it.filter { true } }
  }

  test("a Flowable round trip before unsubscribeOn skips only the expired lookup") {
    assertDelayedDisposal { it.toFlowable(BackpressureStrategy.BUFFER).toObservable() }
  }

  test("a wrapped emitter skips the expired lookup even when unsubscribeOn delays disposal") {
    class Forwarder(private val emitter: ObservableEmitter<Workflow>) {
      fun next(value: Workflow) = emitter.onNext(value)
      fun error(error: Throwable) = emitter.onError(error)
      fun complete() = emitter.onComplete()
    }

    val cancellation = TestScheduler()
    try {
      assertIndependentWorkflow(delayTimeout = true) { lookup ->
        Observable.create { emitter ->
          val target = Forwarder(emitter)
          emitter.setDisposable(lookup.unsubscribeOn(cancellation).subscribe(
            target::next, target::error, target::complete
          ))
        }
      }
    } finally {
      cancellation.triggerActions()
    }
  }

  test("create forwards the deadline through lambdas while an independent same-ID lookup completes") {
    assertIndependentWorkflow { lookup ->
      Observable.create { emitter ->
        emitter.setDisposable(lookup.subscribe(
          { emitter.onNext(it) },
          { emitter.onError(it) },
          { emitter.onComplete() }
        ))
      }
    }
  }

  test("create forwards the deadline through a lambda subscription scheduled on another thread") {
    val scheduler = Schedulers.single()
    assertIndependentWorkflow(subscriptionScheduler = scheduler) { lookup ->
      Observable.create { emitter ->
        emitter.setDisposable(lookup.subscribeOn(scheduler).subscribe(
          { emitter.onNext(it) },
          { emitter.onError(it) },
          { emitter.onComplete() }
        ))
      }
    }
  }

  fun assertIndependentLoggingLookup(
    scheduler: Scheduler? = null,
    delayTimeout: Boolean = false,
    wrap: (Disposable, Disposable) -> Disposable = { forwarded, _ -> forwarded }
  ) {
    val logged = CompletableFuture<Boolean>()
    assertIndependentWorkflow(subscriptionScheduler = scheduler, delayTimeout = delayTimeout, subscribe = { lookup, independent ->
      Observable.create<Workflow> { emitter ->
        val monitored = lookup.subscribe(
          {
            logged.complete(emitter.isDisposed)
            independent.onNext(it)
          },
          independent::onError,
          independent::onComplete
        )
        independent.onSubscribe(monitored)
        val forwarded = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
        emitter.setDisposable(wrap(forwarded, monitored))
      }.let { if (scheduler == null) it else it.subscribeOn(scheduler) }
    }) { it }
    assertTrue(logged.isDone)
  }

  listOf(false, true).forEach { asynchronous ->
    test("create can await a same-ID lookup that logs the emitter state (async=$asynchronous)") {
      MockWebServer().use { server ->
        repeat(2) { server.enqueue(MockResponse(body = """{"id":"workflow-id","status":"success"}""")) }
        server.start()
        val url = server.url("/api/").toString()
        val api = if (asynchronous) CircleCIAPIClient.async("test-token", url) else CircleCIAPIClient("test-token", url)
        val client = api.clientV2()
        val decorated = object : CircleCIAPIClientV2 by client {
          override fun getWorkflowById(workflowId: String) = Observable.create<Workflow> { emitter ->
            val lookup = client.getWorkflowById(workflowId)
            val logged = TestObserver<Boolean>()
            logged.onSubscribe(lookup.subscribe(
              { logged.onNext(emitter.isDisposed) }, logged::onError, logged::onComplete
            ))
            logged.awaitDone(5, SECONDS).assertResult(false)
            emitter.setDisposable(lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete))
          }
        }
        decorated.waitForWorkflow("workflow-id", 1.seconds, 10.seconds).test()
          .awaitDone(8, SECONDS).assertValue { it.status == "success" }.assertComplete().assertNoErrors()
        assertEquals(2, server.requestCount)
      }
    }
  }

  test("an observer behind hide owns only the lookup linked to its disposable") {
    val subscription = SerialDisposable()
    val downstream = TestObserver<Workflow>()
    Observable.unsafeCreate<Workflow> { observer ->
      observer.onSubscribe(subscription)
      assertTrue(observer.canCheckDisposalBeforeRegistration(subscription))
      assertFalse(observer.canCheckDisposalBeforeRegistration(SerialDisposable()))
    }.hide().subscribe(downstream)
    downstream.dispose()
    assertTrue(subscription.isDisposed)
  }

  test("a lookup without an onNext callback can still belong to its completion observer") {
    val owner = TestObserver<Workflow>()
    val lookup = LambdaObserver<Workflow>(null, {}, owner::onComplete, {})
    val subscription = SerialDisposable()
    lookup.onSubscribe(subscription)
    assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
    owner.onSubscribe(lookup)
    assertTrue(lookup.canCheckDisposalBeforeRegistration(subscription))
    owner.dispose()
    assertTrue(subscription.isDisposed)
  }

  test("a missing onNext callback does not prevent ownership of a lookup with a completion side effect") {
    val completed = CountDownLatch(1)
    val lookup = LambdaObserver<Workflow>(null, {}, completed::countDown, {})
    val subscription = SerialDisposable()
    lookup.onSubscribe(subscription)
    assertTrue(lookup.canCheckDisposalBeforeRegistration(subscription))
    lookup.dispose()
    assertTrue(subscription.isDisposed)
  }

  test("an error callback forwarding to the emitter still needs registration even when it records errors") {
    Observable.create<Workflow> { emitter ->
      val errors = mutableListOf<Throwable>()
      val lookup = LambdaObserver<Workflow>({}, { error ->
        errors.add(error)
        emitter.onError(error)
      }, {}, {})
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
      lookup.dispose()
      emitter.onComplete()
    }.test().assertResult()
  }

  test("an error result must also be captured by onNext to establish independent ownership") {
    Observable.create<Workflow> { emitter ->
      val errors = AtomicReference<Throwable>()
      val values = AtomicReference<Workflow>()
      val onError = Consumer<Throwable> {
        errors.set(it)
        emitter.onError(it)
      }
      listOf(null, Consumer<Workflow> { values.set(it) }).forEach { onNext ->
        val lookup = LambdaObserver<Workflow>(onNext, onError, {}, {})
        val subscription = SerialDisposable()
        lookup.onSubscribe(subscription)
        assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
        lookup.dispose()
      }
      emitter.onComplete()
    }.test().assertResult()
  }

  test("an onSubscribe callback registering the emitter is not independent") {
    Observable.create<Workflow> { emitter ->
      val lookup = LambdaObserver<Workflow>({}, {}, {}, emitter::setDisposable)
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
      emitter.onComplete()
      assertTrue(subscription.isDisposed)
    }.test().assertResult()
  }

  test("completion can log emitter disposal to a future separate from the workflow result") {
    Observable.create<Workflow> { emitter ->
      val result = CompletableFuture<Workflow>()
      val logged = CompletableFuture<Boolean>()
      val lookup = LambdaObserver<Workflow>({ result.complete(it) }, { result.completeExceptionally(it) }, {
        logged.complete(emitter.isDisposed)
      }, {})
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertTrue(lookup.canCheckDisposalBeforeRegistration(subscription))
      lookup.onComplete()
      assertFalse(logged.join())
      emitter.onComplete()
    }.test().assertResult()
  }

  test("a shared emitter is not a shared result when forwarding values and errors") {
    Observable.create<Workflow> { emitter ->
      val count = AtomicInteger()
      val lookup = LambdaObserver<Workflow>({
        count.incrementAndGet()
        emitter.onNext(it)
      }, emitter::onError, {}, {})
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
      lookup.dispose()
      emitter.onComplete()
    }.test().assertResult()
  }

  test("forwarding completion still needs registration when only the value and error share a result") {
    Observable.create<Workflow> { emitter ->
      val result = CompletableFuture<Workflow>()
      val completed = CountDownLatch(1)
      val lookup = LambdaObserver<Workflow>({ result.complete(it) }, { result.completeExceptionally(it) }, {
        completed.countDown()
        emitter.onComplete()
      }, {})
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
      lookup.onComplete()
    }.test().assertResult()
  }

  test("forwarding completion still needs registration when onComplete shares the onNext result") {
    Observable.create<Workflow> { emitter ->
      val result = AtomicReference<Workflow>()
      val lookup = LambdaObserver<Workflow>({ result.set(it) }, { result.set(null) }, {
        result.set(null)
        emitter.onComplete()
      }, {})
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
      lookup.dispose()
      emitter.onComplete()
    }.test().assertResult()
  }

  test("a lookup without a completion callback has no identifiable callback owner") {
    val lookup = LambdaObserver<Workflow>({}, {}, null, {})
    assertFalse(lookup.canCheckDisposalBeforeRegistration(SerialDisposable()))
  }

  test("an empty completion callback does not make a forwarding subscription independent") {
    Observable.create<Workflow> { emitter ->
      val lookup = LambdaObserver<Workflow>(emitter::onNext, emitter::onError, {}, {})
      val subscription = SerialDisposable()
      lookup.onSubscribe(subscription)
      assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
      emitter.onComplete()
    }.test().assertResult()
  }

  test("a lookup with a completion side effect owns only its own subscription") {
    val completed = CountDownLatch(1)
    val lookup = LambdaObserver<Workflow>({}, {}, completed::countDown, {})
    val subscription = SerialDisposable()
    lookup.onSubscribe(subscription)
    assertFalse(lookup.canCheckDisposalBeforeRegistration(SerialDisposable()))
    assertTrue(lookup.canCheckDisposalBeforeRegistration(subscription))
    lookup.dispose()
    assertTrue(subscription.isDisposed)
  }

  test("forwarding values to another observer prevents treating the lookup as independent") {
    val downstream = TestObserver<Workflow>()
    val lookup = LambdaObserver<Workflow>(downstream::onNext, {}, {}, {})
    val subscription = SerialDisposable()
    lookup.onSubscribe(subscription)
    assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
    lookup.dispose()
  }

  test("a primitive counter does not prevent independent ownership") {
    val counter = object : Consumer<Workflow> {
      var count = 0
      override fun accept(value: Workflow) { count++ }
    }
    val lookup = LambdaObserver<Workflow>(counter, {}, {}, {})
    val subscription = SerialDisposable()
    lookup.onSubscribe(subscription)
    assertTrue(lookup.canCheckDisposalBeforeRegistration(subscription))
    lookup.dispose()
  }

  test("a completion callback alone does not establish ownership of a queued lookup") {
    val monitored = TestObserver<Workflow>()
    val wrapper = object : Observer<Workflow> by monitored {}
    val lookup = LambdaObserver<Workflow>({}, {}, monitored::onComplete, {})
    val subscription = SerialDisposable()
    assertTrue(wrapper.canCheckDisposalBeforeRegistration(subscription))
    assertFalse(monitored.canCheckDisposalBeforeRegistration(subscription))
    assertFalse(LambdaObserver<Workflow>({}, {}, wrapper::onComplete, {}).canCheckDisposalBeforeRegistration(subscription))
    assertFalse(lookup.canCheckDisposalBeforeRegistration(subscription))
    monitored.onSubscribe(lookup)
    assertFalse(monitored.canCheckDisposalBeforeRegistration(subscription))
    assertTrue(lookup.canCheckDisposalBeforeRegistration(subscription))
    monitored.dispose()
  }

  fun assertQueuedLookupBeforeRegistration(
    queueForwarded: Boolean,
    expireBeforeEnqueue: Boolean = false,
    response: MockResponse = MockResponse(body = """{"id":"workflow-id","status":"success"}"""),
    subscribeIndependent: ((Observable<Workflow>, ObservableEmitter<Workflow>) -> TestObserver<*>)? = null
  ) {
    withSerialIo { io ->
      val release = CountDownLatch(1)
      val clock = TestScheduler()
      val timer = TestScheduler()
      val logged = TestObserver<Boolean>()
      var independent: TestObserver<*> = logged
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.target == "/api/v2/me") {
              release.await(10, SECONDS)
              return MockResponse(body = USER_JSON)
            }
            return response
          }
        }
        server.start()
        val api = CircleCIAPIClient.async("test-token", server.url("/api/").toString())
        api.okHttpV2.dispatcher.maxRequests = 1
        val client = api.clientV2()
        val held = client.getMe().test()
        val decorated = object : CircleCIAPIClientV2 by client {
          override fun getWorkflowById(workflowId: String) = Observable.create<Workflow> { emitter ->
            val lookup = client.getWorkflowById(workflowId)
            fun forward() = lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
            val forwarded = if (queueForwarded) forward() else null
            if (expireBeforeEnqueue) clock.advanceTimeBy(1, SECONDS)
            fun expireAndRelease() {
              awaitIo(io)
              clock.advanceTimeTo(1, SECONDS)
              release.countDown()
            }
            if (subscribeIndependent != null) {
              independent = subscribeIndependent(Observable.unsafeCreate { observer ->
                lookup.subscribe(observer)
                expireAndRelease()
              }, emitter)
            } else {
              logged.onSubscribe(lookup.subscribe(
                { logged.onNext(emitter.isDisposed) }, logged::onError, logged::onComplete
              ))
              expireAndRelease()
            }
            independent.awaitDone(5, SECONDS)
            emitter.setDisposable(forwarded ?: forward())
          }
        }
        try {
          assertEquals("/api/v2/me", server.takeRequest(5, SECONDS)?.target)
          val wait = decorated.waitForWorkflow(
            "workflow-id", 1.seconds, 1.seconds, Schedulers.trampoline(), timer,
            nanoTime = { clock.now(TimeUnit.NANOSECONDS) }
          ).test()
          independent.assertComplete().assertNoErrors().assertValueCount(1)
          if (subscribeIndependent == null) logged.assertResult(true)
          timer.advanceTimeBy(1, SECONDS)
          wait.assertFailure(TimeoutException::class.java)
          held.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          awaitIo(io)
          assertEquals(2, server.requestCount)
        } finally {
          release.countDown()
          independent.dispose()
          held.dispose()
        }
      }
    }
  }

  test("create can await a queued same-ID lookup after the poll expires") {
    assertQueuedLookupBeforeRegistration(queueForwarded = false)
  }

  test("create can await an independent same-ID lookup enqueued after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true, expireBeforeEnqueue = true) { lookup, _ -> lookup.test() }
  }

  test("create can await a queued same-ID lookup with a direct TestObserver after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ -> lookup.test() }
  }

  test("create can await a queued same-ID lookup with a plain observer after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ ->
      Observable.fromCallable {
        val result = CompletableFuture<Workflow>()
        lookup.subscribe(object : Observer<Workflow> {
          override fun onSubscribe(d: Disposable) = Unit
          override fun onNext(value: Workflow) { result.complete(value) }
          override fun onError(e: Throwable) { result.completeExceptionally(e) }
          override fun onComplete() = Unit
        })
        result.get(5, SECONDS)
      }.test()
    }
  }

  test("create can await a plain observer that logs the emitter state after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, emitter ->
      Observable.fromCallable {
        val result = CompletableFuture<Workflow>()
        val logged = AtomicBoolean()
        lookup.subscribe(object : Observer<Workflow> {
          override fun onSubscribe(d: Disposable) = Unit
          override fun onNext(value: Workflow) {
            logged.set(emitter.isDisposed)
            result.complete(value)
          }
          override fun onError(e: Throwable) { result.completeExceptionally(e) }
          override fun onComplete() = Unit
        })
        result.get(5, SECONDS).also { assertTrue(logged.get()) }
      }.test()
    }
  }

  test("create can wait on a latch for a plain observer that logs the expired emitter state") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, emitter ->
      Observable.fromCallable {
        val completed = CountDownLatch(1)
        val logged = AtomicBoolean()
        val result = AtomicReference<Result<Workflow>>()
        lookup.subscribe(object : Observer<Workflow> {
          override fun onSubscribe(d: Disposable) = Unit
          override fun onNext(value: Workflow) {
            logged.set(emitter.isDisposed)
            result.set(Result.success(value))
          }
          override fun onError(e: Throwable) {
            result.set(Result.failure(e))
            completed.countDown()
          }
          override fun onComplete() = completed.countDown()
        })
        assertTrue(completed.await(5, SECONDS))
        assertTrue(logged.get())
        checkNotNull(result.get()).getOrThrow()
      }.test()
    }
  }

  test("create can await a queued same-ID lookup with a delegating observer after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ ->
      TestObserver<Workflow>().also { owner ->
        lookup.subscribe(object : Observer<Workflow> by owner {})
      }
    }
  }

  test("delegated disposal establishes ownership only for the same observer and subscription") {
    val owner = TestObserver<Workflow>()
    val other = TestObserver<Workflow>()
    val subscription = SerialDisposable()
    owner.onSubscribe(subscription)
    val split = object : Observer<Workflow> by owner, Disposable by other {}
    val shared = object : Observer<Workflow> by owner, Disposable by owner {}
    assertFalse(split.canCheckDisposalBeforeRegistration(subscription))
    assertFalse(shared.canCheckDisposalBeforeRegistration(SerialDisposable()))
    owner.dispose()
  }

  test("create can await a queued lookup when the observer also delegates disposal to its owner") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ ->
      TestObserver<Workflow>().also { owner ->
        lookup.subscribe(object : Observer<Workflow> by owner, Disposable by owner {})
      }
    }
  }

  test("create can await a queued same-ID lookup through hide after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ -> lookup.hide().test() }
  }

  fun assertQueuedFuture(withCompletion: Boolean) {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ ->
      Observable.fromCallable {
        val result = CompletableFuture<Workflow>()
        val completed = CountDownLatch(1)
        val onNext = object : Consumer<Workflow> {
          var count = 0
          override fun accept(value: Workflow) {
            count++
            result.complete(value)
          }
        }
        val onError = Consumer<Throwable> { result.completeExceptionally(it) }
        val subscription = if (withCompletion) {
          lookup.subscribe(onNext, onError, completed::countDown)
        } else {
          lookup.subscribe(onNext, onError)
        }
        try {
          result.orTimeout(5, SECONDS).join().also {
            if (withCompletion) assertTrue(completed.await(5, SECONDS))
            assertEquals(1, onNext.count)
          }
        } finally {
          subscription.dispose()
        }
      }.test()
    }
  }

  test("create can join a future completed by an independent queued lookup after expiry") {
    assertQueuedFuture(withCompletion = false)
  }

  test("create can await a queued lookup with a primitive counter and an onComplete callback after expiry") {
    assertQueuedFuture(withCompletion = true)
  }

  test("create can await a queued future whose onNext logs the emitter state after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, emitter ->
      Observable.fromCallable {
        val result = CompletableFuture<Workflow>()
        val logged = AtomicBoolean()
        val completed = CountDownLatch(1)
        val subscription = lookup.subscribe(
          {
            logged.set(emitter.isDisposed)
            result.complete(it)
          },
          { result.completeExceptionally(it) },
          completed::countDown
        )
        try {
          result.get(5, SECONDS).also {
            assertTrue(logged.get())
            assertTrue(completed.await(5, SECONDS))
          }
        } finally {
          subscription.dispose()
        }
      }.test()
    }
  }

  test("create can await a queued future whose onError logs the emitter state after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true, response = MockResponse(code = 503)) { lookup, emitter ->
      Observable.fromCallable {
        val result = CompletableFuture<Workflow>()
        val logged = AtomicBoolean()
        val subscription = lookup.subscribe(
          { result.complete(it) },
          {
            logged.set(emitter.isDisposed)
            result.completeExceptionally(it)
          },
          {}
        )
        try {
          val status = result.handle { _, error -> (error as HttpException).code() }.get(5, SECONDS)
          assertTrue(logged.get())
          assertEquals(503, status)
          status
        } finally {
          subscription.dispose()
        }
      }.test()
    }
  }

  test("create can await independent completion that logs the expired emitter state before registration") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true, expireBeforeEnqueue = true) { lookup, emitter ->
      Observable.fromCallable {
        val result = CompletableFuture<Workflow>()
        val logged = AtomicBoolean()
        val completed = CountDownLatch(1)
        val subscription = lookup.subscribe(
          { result.complete(it) },
          { result.completeExceptionally(it) },
          {
            logged.set(emitter.isDisposed)
            completed.countDown()
          }
        )
        try {
          assertTrue(completed.await(5, SECONDS))
          assertTrue(logged.get())
          result.get(5, SECONDS)
        } finally {
          subscription.dispose()
        }
      }.test()
    }
  }

  test("create can await a queued lookup that records the emitter state without a future") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, emitter ->
      Observable.fromCallable {
        val result = AtomicReference<Result<Workflow>>()
        val logged = AtomicBoolean()
        val completed = CountDownLatch(1)
        val subscription = lookup.subscribe(
          {
            logged.set(emitter.isDisposed)
            result.set(Result.success(it))
          },
          {
            logged.set(emitter.isDisposed)
            result.set(Result.failure(it))
            completed.countDown()
          },
          completed::countDown
        )
        try {
          assertTrue(completed.await(5, SECONDS))
          assertTrue(logged.get())
          checkNotNull(result.get()).getOrThrow()
        } finally {
          subscription.dispose()
        }
      }.test()
    }
  }

  test("blockingFirst inside create receives the independent queued lookup after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ ->
      Observable.fromCallable { lookup.timeout(5, SECONDS).blockingFirst() }.test()
    }
  }

  test("firstOrError blockingGet inside create receives the independent queued lookup after expiry") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true) { lookup, _ ->
      Observable.fromCallable { lookup.timeout(5, SECONDS).firstOrError().blockingGet() }.test()
    }
  }

  test("only the independent queued lookup starts when the poll expires before setDisposable") {
    assertQueuedLookupBeforeRegistration(queueForwarded = true)
  }

  test("reading the poll emitter for logging leaves an independent same-ID lookup eligible") {
    assertIndependentLoggingLookup()
  }

  test("a monitored same-ID lookup can log the poll emitter state without inheriting its deadline") {
    assertIndependentLoggingLookup { forwarded, monitored ->
      val closeable = AutoCloseable { monitored.dispose() }
      object : Disposable by forwarded, AutoCloseable by closeable {
        val observed get() = monitored
      }
    }
  }

  test("a custom disposable cancels only the forwarded lookup while monitoring another lookup") {
    assertIndependentLoggingLookup { forwarded, monitored ->
      object : Disposable {
        val observed = monitored
        override fun dispose() = forwarded.dispose()
        override fun isDisposed() = forwarded.isDisposed
      }
    }
  }

  fun assertExpiryBeforeRegistration(
    forward: (Observable<Workflow>, ObservableEmitter<Workflow>) -> Disposable = { lookup, emitter ->
      lookup.subscribe(emitter::onNext, emitter::onError, emitter::onComplete)
    },
    runIo: (TestScheduler) -> Unit
  ) {
    val io = TestScheduler()
    val clock = TestScheduler()
    val timer = TestScheduler()
    val started = AtomicInteger()
    val transport = OkHttpClient.Builder().eventListener(object : EventListener() {
      override fun callStart(call: Call) {
        started.incrementAndGet()
      }
    }).build()
    val previous = RxJavaPlugins.getIoSchedulerHandler()
    RxJavaPlugins.setIoSchedulerHandler { io }
    try {
      MockWebServer().use { server ->
        server.start()
        val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV2()
        val decorated = object : CircleCIAPIClientV2 by client {
          override fun getWorkflowById(workflowId: String) = Observable.create<Workflow> { emitter ->
            val lookup = client.getWorkflowById(workflowId)
            val forwarded = forward(lookup, emitter)
            clock.advanceTimeBy(1, SECONDS)
            runIo(io)
            emitter.setDisposable(forwarded)
          }
        }
        val wait = decorated.waitForWorkflow(
          "workflow-id", 1.seconds, 1.seconds, Schedulers.trampoline(), timer,
          nanoTime = { clock.now(TimeUnit.NANOSECONDS) }
        ).test()
        io.triggerActions()
        timer.advanceTimeBy(1, SECONDS)
        io.triggerActions()
        wait.assertFailure(TimeoutException::class.java)
        assertEquals(0, started.get())
      }
    } finally {
      RxJavaPlugins.setIoSchedulerHandler(previous)
    }
  }

  test("expiry cancels a plain observer registered with the emitter in onSubscribe") {
    assertExpiryBeforeRegistration(forward = { lookup, emitter ->
      lookup.subscribe(object : Observer<Workflow> {
        override fun onSubscribe(d: Disposable) = emitter.setDisposable(d)
        override fun onNext(value: Workflow) = emitter.onNext(value)
        override fun onError(e: Throwable) = emitter.onError(e)
        override fun onComplete() = emitter.onComplete()
      })
      Disposable.empty()
    }) { it.triggerActions() }
  }

  test("expiry between subscribe and setDisposable prevents the forwarded HTTP call from starting") {
    assertExpiryBeforeRegistration { it.triggerActions() }
  }

  test("expiry before setDisposable blocks forwarding even when subscribe omits onComplete") {
    assertExpiryBeforeRegistration(forward = { lookup, emitter ->
      lookup.subscribe(emitter::onNext, emitter::onError)
    }) { it.triggerActions() }
  }

  test("expiry on another I/O thread waits for setDisposable before admitting the forwarded call") {
    Executors.newSingleThreadExecutor().use { worker ->
      assertExpiryBeforeRegistration { io ->
        worker.submit { io.triggerActions() }.get(5, SECONDS)
      }
    }
  }

  test("an expired emitter lookup stays off the server before the timeout callback runs") {
    assertIndependentLoggingLookup(delayTimeout = true)
  }

  test("create on another thread distinguishes forwarding from logging the same emitter") {
    assertIndependentLoggingLookup(Schedulers.single())
  }

  test("retry announces its subscription early but only the independent same-ID lookup reaches the server") {
    assertIndependentWorkflow { it.retry(1) }
  }

  test("nested retries keep the deadline on the forwarded same-ID lookup") {
    assertIndependentWorkflow { it.retry(1).retry(1) }
  }

  fun assertRetryForwarding(wrap: (Observable<Workflow>) -> Observable<Workflow>) {
    assertIndependentWorkflow(subscribe = { lookup, independent ->
      object : Observable<Workflow>() {
        override fun subscribeActual(observer: Observer<in Workflow>) {
          wrap(lookup).subscribe(independent)
          wrap(lookup).subscribe(observer)
        }
      }
    }) { it.retry(1) }
  }

  test("a buffered Flowable round trip skips only the expired same-ID lookup") {
    assertIndependentWorkflow { it.toFlowable(BackpressureStrategy.BUFFER).toObservable() }
  }

  test("retry keeps the deadline through a buffered Flowable round trip") {
    assertIndependentWorkflow { it.toFlowable(BackpressureStrategy.BUFFER).toObservable().retry(1) }
  }

  test("onSubscribe forwards the deadline through an opaque cancellation callback") {
    assertIndependentWorkflow { lookup ->
      fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
        override fun onSubscribe(d: Disposable) {
          val resources = listOf(d)
          observer.onSubscribe(Disposable.fromAction { resources.forEach(Disposable::dispose) })
        }
      }
      lookup.lift { downstream -> wrap(downstream) }
    }
  }

  test("singleElement keeps the expired poll off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { it.singleElement().toObservable() }
  }

  test("retry after a Maybe mapping keeps only the expired poll off the server") {
    assertIndependentWorkflow { lookup -> lookup.singleElement().map { it }.toObservable().retry(1) }
  }

  test("retry after a Single mapping keeps only the expired poll off the server") {
    assertIndependentWorkflow { lookup -> lookup.singleOrError().map { it }.toObservable().retry(1) }
  }

  test("retry around a custom Observable only applies the deadline to its forwarded observer") {
    assertRetryForwarding { it }
  }

  test("monitoring the retry observer does not expire an independent same-ID lookup") {
    assertIndependentWorkflow(subscribe = { lookup, independent ->
      Observable.unsafeCreate { observer ->
        lookup.subscribe(object : Observer<Workflow> by independent {
          val monitored = observer
        })
        lookup.subscribe(observer)
      }
    }) { it.retry(1) }
  }

  test("retry distinguishes independent and forwarded observers behind identical hide operators") {
    assertRetryForwarding { it.hide() }
  }

  test("retry preserves only the forwarded deadline when both wrappers hold another observer") {
    assertRetryForwarding { lookup ->
      fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
        val other = TestObserver<T>()
      }
      lookup.lift<Workflow> { downstream -> wrap(downstream) }.map { it }
    }
  }

  test("retry ignores a non-disposable parent when identifying the forwarded observer") {
    assertRetryForwarding { lookup ->
      fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
        val downstream = observer
        val parent = Any()
      }
      lookup.lift { downstream -> wrap(downstream) }
    }
  }

  test("retry preserves the queued deadline through a custom forwarding disposable") {
    assertIndependentWorkflow { lookup ->
      fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
        override fun onSubscribe(d: Disposable) {
          observer.onSubscribe(object : Disposable by d {})
        }
      }
      lookup.lift<Workflow> { downstream -> wrap(downstream) }.retry(1)
    }
  }

  fun assertDisposalCallback(
    decorate: (Observable<Workflow>) -> Observable<Workflow> = { it },
    forward: (Disposable) -> Disposable
  ) {
    assertRetryForwarding { lookup ->
      fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
        override fun onSubscribe(d: Disposable) {
          observer.onSubscribe(forward(d))
        }
      }
      decorate(lookup).lift { downstream -> wrap(downstream) }
    }
  }

  test("retry preserves the queued deadline through a composite disposable") {
    assertDisposalCallback { d -> CompositeDisposable(d) }
  }

  test("retry preserves the queued deadline through a hidden subscription in a composite disposable") {
    assertDisposalCallback({ it.hide() }) { d -> CompositeDisposable(d) }
  }

  test("retry preserves the queued deadline through an action that disposes the upstream") {
    assertDisposalCallback { d -> Disposable.fromAction { d.dispose() } }
  }

  test("retry preserves the queued deadline through an action that disposes a list of resources") {
    assertDisposalCallback { d ->
      val resources = listOf(d)
      Disposable.fromAction { resources.forEach(Disposable::dispose) }
    }
  }

  test("retry preserves the queued deadline through an action that disposes a set of resources") {
    assertDisposalCallback { d ->
      val resources = setOf(d)
      Disposable.fromAction { resources.forEach(Disposable::dispose) }
    }
  }

  test("retry preserves the queued deadline through a runnable that disposes the upstream") {
    assertDisposalCallback { d -> Disposable.fromRunnable { d.dispose() } }
  }

  test("subscribeOn keeps the expired poll off the server while the independent same-ID lookup proceeds") {
    val scheduler = Schedulers.single()
    assertIndependentWorkflow(subscriptionScheduler = scheduler) { it.subscribeOn(scheduler) }
  }

  test("subscribeOn starts after timeout while unsubscribeOn still holds the cancellation") {
    val scheduler = TestScheduler()
    assertIndependentWorkflow(lateSubscription = scheduler) { it.subscribeOn(scheduler) }
  }

  test("subscribeOn after a Single mapping keeps only the expired poll off the server") {
    val scheduler = Schedulers.single()
    assertIndependentWorkflow(subscriptionScheduler = scheduler) { lookup ->
      lookup.singleOrError().map { it }.toObservable().subscribeOn(scheduler)
    }
  }

  test("subscribeOn around the decorator keeps same-ID subscriptions separate on the worker") {
    val scheduler = Schedulers.single()
    assertIndependentWorkflow(subscriptionScheduler = scheduler, decorate = { it.subscribeOn(scheduler) }) {
      it.map { workflow -> workflow }
    }
  }

  test("timeout keeps the expired poll off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { it.timeout(10, SECONDS) }
  }

  test("map after retry keeps the expired poll off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { it.retry(1).map { workflow -> workflow } }
  }

  test("retry around the entire decorator leaves the independent same-ID subscription eligible") {
    assertIndependentWorkflow(
      beforeCleanup = { independent ->
        independent.awaitDone(5, SECONDS).assertValue { it.id == "independent" }.assertComplete().assertNoErrors()
      },
      decorate = { it.retry(1) }
    ) { it }
  }

  test("flatMap keeps the expired inner lookup off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { lookup -> Observable.just(Unit).hide().flatMap { lookup } }
  }

  test("a static upstream field cannot claim the inner lookup's subscription") {
    assertIndependentWorkflow { lookup ->
      Observable.just(Unit).hide().flatMap {
        lookup.lift<Workflow> { downstream -> StaticUpstreamObserver(downstream) }
      }
    }
  }

  test("concatMap keeps the expired inner lookup off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { lookup -> Observable.just(1).hide().concatMap { lookup } }
  }

  test("switchMap keeps the expired inner lookup off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { lookup -> Observable.just(Unit).hide().switchMap { lookup } }
  }

  test("switchMap forwards the deadline when the inner lookup subscribes on another thread") {
    val scheduler = Schedulers.single()
    assertIndependentWorkflow(subscriptionScheduler = scheduler) { lookup ->
      Observable.just(Unit).hide().switchMap { lookup.subscribeOn(scheduler) }
    }
  }

  test("zipWith keeps the expired poll off the server while the independent same-ID lookup proceeds") {
    assertIndependentWorkflow { lookup -> lookup.zipWith(Observable.just(Unit)) { workflow, _ -> workflow } }
  }

  test("a custom observer forwards the deadline only to the polled subscription") {
    assertIndependentWorkflow { lookup ->
      fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {}
      lookup.lift { downstream -> wrap(downstream) }
    }
  }

  test("blocked success callbacks leave room for another async request") {
    assertAsyncRequestProgress(MockResponse(body = USER_JSON)) { callback ->
      clientV2().getMe().doOnNext { callback() }.test()
    }
  }

  test("an eligible host bypasses a saturated host and eligible requests start in arrival order") {
    withSerialIo { io ->
      val release = listOf("held", "oldest", "newest").associateWith { CountDownLatch(1) }
      val transport = OkHttpClient.Builder().dispatcher(okhttp3.Dispatcher().apply {
        maxRequests = 4
        maxRequestsPerHost = 1
      }).build()
      val subscriptions = CompositeDisposable()
      MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            val id = request.target.substringBeforeLast('/').substringAfterLast('/')
            release[id]?.await(10, SECONDS)
            return MockResponse(body = """{"items":[],"next_page_token":null}""")
          }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val baseUrl = server.url("/api/").newBuilder().host("127.0.0.1").build()
        val api = CircleCIAPIClient.async("test-token", baseUrl.toString(), transport, maxPendingCalls = 4)
        val client = api.clientV2()
        val otherHost = api.clientV2(server.url("/api/v2/").newBuilder().host("localhost").build().toString())
        fun subscribe(id: String) = client.getPipelineWorkflows(id).test().also(subscriptions::add)
        fun assertStarted(id: String) {
          assertEquals("/api/v2/pipeline/$id/workflow", server.takeRequest(5, SECONDS)?.target)
        }
        try {
          val held = subscribe("held")
          assertStarted("held")
          val canceledHead = subscribe("canceled-head")
          val oldest = subscribe("oldest")
          val canceledMiddle = subscribe("canceled-middle")
          val newest = subscribe("newest")
          awaitIo(io)
          // The other host can start immediately even though all pending slots are occupied.
          val bypass = otherHost.getPipelineWorkflows("bypass").test().also(subscriptions::add)
          assertStarted("bypass")
          bypass.awaitDone(5, SECONDS).assertComplete().assertNoErrors()

          canceledHead.dispose()
          canceledMiddle.dispose()
          awaitIo(io)
          assertTrue(transport.dispatcher.queuedCalls().isEmpty())
          held.assertEmpty()
          oldest.assertEmpty()
          newest.assertEmpty()

          transport.dispatcher.maxRequests = 1
          val laterOtherHost = otherHost.getPipelineWorkflows("later-other-host").test().also(subscriptions::add)
          awaitIo(io)
          release.getValue("held").countDown()
          held.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          assertStarted("oldest")
          release.getValue("oldest").countDown()
          oldest.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          assertStarted("newest")
          release.getValue("newest").countDown()
          newest.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          assertStarted("later-other-host")
          laterOtherHost.awaitDone(5, SECONDS).assertComplete().assertNoErrors()
          canceledHead.assertEmpty()
          canceledMiddle.assertEmpty()
          assertEquals(5, server.requestCount)
        } finally {
          subscriptions.dispose()
          release.values.forEach { it.countDown() }
        }
      }
    }
  }

  test("blocked error callbacks leave room for another async request") {
    assertAsyncRequestProgress(MockResponse(code = 500)) { callback ->
      clientV2().getMe().doOnError {
        assertEquals(500, (it as HttpException).code())
        callback()
      }.test()
    }
  }

  test("blocked Completable completion callbacks leave room for another async request") {
    val request = DeleteSshKeyRequest(fingerprint = "aa:bb:cc:dd", hostname = "example.com")
    assertAsyncRequestProgress(MockResponse(code = 204)) { callback ->
      client().deleteSshKey("example-org", "example-project", request).doOnComplete(callback).test()
    }
  }
})

private const val USER_JSON = """{"id":"user-id","login":"octocat","name":"Octocat"}"""

private fun assertAsyncRequestProgress(
  response: MockResponse,
  subscribe: CircleCIAPIClient.(() -> Unit) -> Disposable,
) {
  val blockedCallbacks = CountDownLatch(5)
  val releaseCallbacks = CompletableFuture<Unit>()
  val subscriptions = CompositeDisposable()
  MockWebServer().use { server ->
    server.start()
    repeat(5) { server.enqueue(response) }
    server.enqueue(MockResponse(body = USER_JSON))
    server.enqueue(MockResponse(code = 503))
    val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString())
    try {
      repeat(5) {
        subscriptions.add(client.subscribe {
          assertOutsideOkHttpDispatcher()
          blockedCallbacks.countDown()
          releaseCallbacks.join()
        })
      }
      assertTrue(blockedCallbacks.await(5, SECONDS), "The first five callbacks should be blocked")
      val notifications = mutableListOf<String>()
      val sixth = client.clientV2().getMe()
        .doOnNext {
          assertOutsideOkHttpDispatcher()
          notifications.add("onNext")
        }
        .doOnComplete {
          assertOutsideOkHttpDispatcher()
          notifications.add("onComplete")
        }
        .test().also(subscriptions::add)
      sixth.awaitDone(5, SECONDS).assertResult(User("user-id", "octocat", "Octocat"))
      assertEquals(listOf("onNext", "onComplete"), notifications)

      client.clientV2().getMe()
        .doOnError { assertOutsideOkHttpDispatcher() }
        .test().also(subscriptions::add)
        .awaitDone(5, SECONDS)
        .assertFailure(HttpException::class.java)
        .assertError { (it as HttpException).code() == 503 }
      assertEquals(7, server.requestCount)
    } finally {
      releaseCallbacks.complete(Unit)
      subscriptions.dispose()
    }
  }
}

private class CancellableWithStaticObserver(private val forwarded: Disposable) : Cancellable {
  override fun cancel() = forwarded.dispose()

  companion object {
    val unrelated: Disposable = LambdaObserver<Workflow>({}, {}, {}, {})
  }
}

private class StaticUpstreamObserver<T : Any>(observer: Observer<T>) : Observer<T> by observer {
  companion object {
    val upstream = AtomicReference<Disposable>()
  }
}

private fun assertOutsideOkHttpDispatcher() {
  assertFalse(Thread.currentThread().name.startsWith("OkHttp"), "Notifications should run outside OkHttp")
}

private fun HttpServer.baseUrl() = "http://127.0.0.1:${address.port}/api/"

private fun HttpExchange.respondWithUser() {
  val body = USER_JSON.toByteArray()
  responseHeaders.set("Content-Type", "application/json")
  sendResponseHeaders(200, body.size.toLong())
  responseBody.write(body)
}
