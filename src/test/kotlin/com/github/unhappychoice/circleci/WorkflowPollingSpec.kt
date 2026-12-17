package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.BackpressureStrategy
import io.reactivex.rxjava3.core.FlowableSubscriber
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.internal.operators.observable.ObservableFilter
import io.reactivex.rxjava3.internal.operators.observable.ObservableMap
import io.reactivex.rxjava3.internal.operators.observable.ObservableUnsubscribeOn
import io.reactivex.rxjava3.observers.DefaultObserver
import io.reactivex.rxjava3.observers.TestObserver
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import io.reactivex.rxjava3.subjects.PublishSubject
import io.reactivex.rxjava3.subscribers.TestSubscriber
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.Invocation
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

object WorkflowPollingSpec : Spek({
    test("a static disposable does not obscure the operator's instance subscription") {
        val subscription = Disposable.empty()
        assertEquals(subscription, OperatorWithStaticDisposable(subscription).singleInstanceFieldValue(Disposable::class.java))
    }

    test("an inaccessible field in a closed JDK module stops operator traversal") {
        val reference = AtomicReference(Disposable.empty())
        assertNull(reference.singleInstanceFieldValue(Any::class.java))
    }

    test("an inaccessible capture prevents identifying a cleanup target") {
        val reference = AtomicReference(Disposable.empty())
        assertNull(reference.readableCaptures(Any::class.java))
    }

    test("a missing or inaccessible onNext field cannot establish a shared result") {
        val result = AtomicReference<Workflow>()
        assertFalse(Any().sharesResultWithOnNext(result))
        assertFalse(AtomicReference(result).sharesResultWithOnNext(result))
    }

    test("an inaccessible capture in onNext cannot establish a shared result") {
        val result = AtomicReference<Workflow>()
        val observer = object {
            val onNext = AtomicReference(result)
        }
        assertFalse(observer.sharesResultWithOnNext(result))
    }

    test("a callback with inaccessible captures cannot establish independent ownership") {
        val callback = AtomicReference(TestObserver<Workflow>())
        assertFalse(callback.isIndependentCallback())
    }

    test("inaccessible captures cannot establish independent ownership even with a permissive predicate") {
        val reference = AtomicReference(Disposable.empty())
        assertFalse(reference.allCapturesMatch { _, _ -> true })
    }

    test("an inaccessible reference to the subscription owner cannot establish delegation") {
        val subscription = SerialDisposable()
        val owner = TestObserver<Workflow>()
        owner.onSubscribe(subscription)
        assertFalse(AtomicReference(owner).delegatesToOwner(subscription))
        owner.dispose()
    }

    test("a disposable observer without a delegate does not own an unrelated subscription") {
        val observer = object : TestObserver<Workflow>() {}
        assertFalse(observer.hasIndependentOwner(SerialDisposable()))
    }

    test("holding a disposable alone does not establish delegation to an observer") {
        val subscription = SerialDisposable()
        val observer = object : TestObserver<Workflow>() {
            val monitored = subscription
        }
        assertFalse(observer.hasIndependentOwner(subscription))
    }

    test("inaccessible captures cannot establish an independent workflow result") {
        val result = AtomicReference(CompletableFuture<Workflow>())
        assertFalse(result.hasIndependentResult(SerialDisposable()))
    }

    test("a future without a declared result type does not establish independent ownership") {
        Observable.create<Workflow> { emitter ->
            val observer = object : Observer<Workflow> {
                val result: Any = CompletableFuture<Workflow>()
                override fun onSubscribe(d: Disposable) = Unit
                override fun onNext(value: Workflow) = emitter.onNext(value)
                override fun onError(e: Throwable) = emitter.onError(e)
                override fun onComplete() = emitter.onComplete()
            }
            assertFalse(observer.hasIndependentOwner(SerialDisposable()))
            observer.onComplete()
        }.test().assertResult()
    }

    test("a plain observer only owns its workflow result while the future is pending") {
        Observable.create<Workflow> { emitter ->
            val observer = object : Observer<Workflow> {
                val result = CompletableFuture<Workflow>()
                override fun onSubscribe(d: Disposable) = Unit
                override fun onNext(value: Workflow) {
                    result.complete(value)
                }
                override fun onError(e: Throwable) = emitter.onError(e)
                override fun onComplete() = emitter.onComplete()
            }
            val subscription = SerialDisposable()
            assertTrue(observer.hasIndependentOwner(subscription))
            observer.onNext(workflow("success"))
            assertFalse(observer.hasIndependentOwner(subscription))
            observer.onComplete()
        }.test().assertResult()
    }

    test("a Flowable subscriber without a disposable does not establish independent ownership") {
        val downstream = TestSubscriber<Workflow>()
        val subscriber = object : FlowableSubscriber<Workflow> by downstream {}
        Observable.unsafeCreate<Workflow> { observer ->
            val subscription = SerialDisposable()
            observer.onSubscribe(subscription)
            assertFalse(observer.hasIndependentOwner(subscription))
            observer.onComplete()
        }.toFlowable(BackpressureStrategy.MISSING).subscribe(subscriber)
        downstream.assertResult()
    }

    test("a subscribeOn observer without a separate upstream reference does not expose its scheduled task") {
        val scheduledTask = AtomicReference(Disposable.empty())
        assertNull(scheduledTask.subscribeOnUpstream())
    }

    fun assertLookupErrorForwarded(decorate: (Observable<Workflow>) -> Observable<Workflow>) {
        val scheduler = TestScheduler()
        val error = IllegalStateException("Request failed")
        val client = WorkflowPollingClient(decorate(Observable.error(error)))
        val result = client.waitForWorkflow("workflow-id", 1.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.triggerActions()
        result.assertError(error)
        assertEquals(listOf("workflow-id"), client.requestedIds)
    }

    test("an unsubscribeOn lookup still forwards errors when its scheduler is unavailable") {
        assertLookupErrorForwarded { ObservableUnsubscribeOn(it, null) }
    }

    test("a mapped lookup still forwards errors when its mapper is unavailable") {
        assertLookupErrorForwarded { ObservableMap(it, null) }
    }

    test("a filtered lookup still forwards errors when its predicate is unavailable") {
        assertLookupErrorForwarded { ObservableFilter(it, null) }
    }

    test("a map after unsubscribeOn keeps its original workflow transformation") {
        val scheduler = TestScheduler()
        val lookup = Observable.just("success").unsubscribeOn(scheduler).hide().map(::workflow)
        val client = WorkflowPollingClient(lookup)
        val result = client.waitForWorkflow("workflow-id", 1.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.triggerActions()
        result.assertResult(workflow("success"))
    }

    fun assertIndependentLookup(
        scheduler: TestScheduler = TestScheduler(),
        decorate: (Observable<Workflow>) -> Observable<Workflow>
    ) {
        val conditions = mutableListOf<PollStopCondition?>()
        val service = object : CircleCIAPIClientV2 by MockCircleCIAPIClientV2() {
            override fun getWorkflowById(workflowId: String) = Observable.defer {
                conditions.add(pollStopCondition.get())
                Observable.just(workflow("running"))
            }
        }
        val client = PollingV2Client(service, asynchronous = true)
        val decorated = object : CircleCIAPIClientV2 by client {
            override fun getWorkflowById(workflowId: String) = decorate(client.getWorkflowById(workflowId))
        }
        val result = decorated.waitForWorkflow("workflow-id", 1.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.triggerActions()
        result.assertResult(workflow("success"))
        assertNull(conditions.single())
    }

    test("monitoring the poll observer leaves synchronous lookups independent before and after onSubscribe") {
        val scheduler = TestScheduler()
        val service = WorkflowPollingClient(*Array(3) { Observable.just(workflow("running")) })
        val client = PollingV2Client(service, asynchronous = false)
        val decorated = object : CircleCIAPIClientV2 by client {
            override fun getWorkflowById(workflowId: String) = Observable.unsafeCreate<Workflow> { observer ->
                fun checkLookup(id: String) {
                    val independent = TestObserver<Workflow>()
                    client.getWorkflowById(id).subscribe(object : Observer<Workflow> by independent {
                        val monitored = observer
                    })
                    independent.assertResult(workflow("running"))
                }
                checkLookup(workflowId)
                observer.onSubscribe(Disposable.empty())
                checkLookup(workflowId)
                checkLookup("other")
                observer.onNext(workflow("success"))
                observer.onComplete()
            }
        }
        val result = decorated.waitForWorkflow("workflow-id", 1.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.triggerActions()
        result.assertResult(workflow("success"))
        assertEquals(listOf("workflow-id", "workflow-id", "other"), service.requestedIds)
    }

    test("a create callback can forward a plain observable without installing a transport deadline") {
        assertIndependentLookup { lookup ->
            Observable.create { emitter ->
                emitter.setDisposable(lookup.subscribe(
                    { emitter.onNext(workflow("success")) },
                    emitter::onError,
                    emitter::onComplete
                ))
            }
        }
    }

    test("a nested poll started during an independent onSubscribe does not lend it a deadline") {
        assertIndependentLookup { lookup ->
            Observable.defer {
                lookup.doOnSubscribe {
                    val nested = WorkflowPollingClient(Observable.just(workflow("success")))
                    val scheduler = Schedulers.trampoline()
                    nested.waitForWorkflow("workflow-id", 1.seconds, 5.seconds, scheduler, TestScheduler())
                        .test().assertResult(workflow("success"))
                }.test().assertResult(workflow("running"))
                Observable.just(workflow("success"))
            }
        }
    }

    test("an independent same-ID subscription can have its own retry operator") {
        assertIndependentLookup { lookup ->
            Observable.defer {
                lookup.retry(1).test().assertResult(workflow("running"))
                Observable.just(workflow("success"))
            }.retry(1)
        }
    }

    fun assertMonitoredLookup(
        independentLookup: (Observable<Workflow>) -> Observable<Workflow>,
        decorate: (Observable<Workflow>) -> Observable<Workflow>
    ) {
        assertIndependentLookup { lookup ->
            decorate(Observable.unsafeCreate { observer ->
                observer.onSubscribe(Disposable.empty())
                val independent = TestObserver<Workflow>()
                independentLookup(lookup).subscribe(object : Observer<Workflow> by independent {
                    val monitored = observer
                })
                independent.assertResult(workflow("running"))
                observer.onNext(workflow("success"))
                observer.onComplete()
            })
        }
    }

    test("monitoring a hidden poll after onSubscribe leaves a same-ID lookup independent") {
        assertMonitoredLookup({ it }) { it.hide() }
    }

    test("monitoring a hidden poll leaves a same-ID retry independent") {
        assertMonitoredLookup({ it.retry(1) }) { it.hide() }
    }

    test("an unrelated observer array does not make a scheduled lookup part of the monitored poll") {
        fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
            val observers = arrayOf(TestObserver<T>())
        }
        assertMonitoredLookup({ lookup ->
            lookup.subscribeOn(Schedulers.trampoline()).lift { downstream -> wrap(downstream) }
        }) { it.hide() }
    }

    test("an independent retry can monitor a retry observer that already has an upstream") {
        assertMonitoredLookup({ it.retry(1) }) { it.retry(1) }
    }

    test("an independent observer's non-Consumer onNext field does not forward the poll deadline") {
        assertIndependentLookup { lookup ->
            Observable.create<Workflow> { emitter ->
                val independent = TestObserver<Workflow>()
                lookup.subscribe(object : Observer<Workflow> by independent {
                    val onNext: Any = emitter
                })
                independent.assertResult(workflow("running"))
                emitter.onNext(workflow("success"))
                emitter.onComplete()
            }
        }
    }

    test("an independent same-ID callback can capture a serialized emitter without a downstream observer field") {
        val scheduler = TestScheduler()
        assertIndependentLookup(scheduler) { lookup ->
            Observable.create<Workflow> { emitter ->
                val serialized = emitter.serialize()
                lookup.subscribe({ value ->
                    assertEquals(workflow("running"), value)
                    serialized.onNext(workflow("success"))
                }, serialized::onError, serialized::onComplete)
            }.subscribeOn(scheduler)
        }
    }

    test("a cycle in an independent observer chain stops deadline propagation outside the poll scope") {
        val scheduler = TestScheduler()
        assertIndependentLookup(scheduler) { lookup ->
            Observable.defer {
                val values = mutableListOf<Workflow>()
                lookup.subscribe(object : DefaultObserver<Workflow>() {
                    val downstream: Observer<Workflow> = this
                    override fun onNext(value: Workflow) { values.add(value) }
                    override fun onError(error: Throwable) = throw error
                    override fun onComplete() = Unit
                })
                assertEquals(listOf(workflow("running")), values)
                Observable.just(workflow("success"))
            }.subscribeOn(scheduler)
        }
    }

    listOf(SerialDisposable(), CompositeDisposable()).forEach { disposable ->
        test("a same-ID lookup stays independent while the poll's ${disposable.javaClass.simpleName} is empty") {
            assertIndependentLookup { lookup ->
                Observable.create { emitter ->
                    emitter.setDisposable(disposable)
                    lookup.test().assertResult(workflow("running"))
                    emitter.onNext(workflow("success"))
                    emitter.onComplete()
                }
            }
            assertTrue(disposable.isDisposed)
        }
    }

    test("a forwarding disposable can observe an independent subscription during onSubscribe") {
        assertIndependentLookup { lookup ->
            Observable.create { emitter ->
                val independent = TestObserver<Workflow>()
                lookup.doOnSubscribe { monitored ->
                    val forwarded = Disposable.empty()
                    emitter.setDisposable(object : Disposable by forwarded {
                        val observed = monitored
                    })
                }.subscribe(independent)
                independent.assertResult(workflow("running"))
                emitter.onNext(workflow("success"))
                emitter.onComplete()
            }
        }
    }

    test("a poll composite leaves a separate same-ID subscription independent") {
        val child = SerialDisposable()
        assertIndependentLookup { lookup ->
            Observable.create { emitter ->
                emitter.setDisposable(CompositeDisposable(child))
                lookup.test().assertResult(workflow("running"))
                assertFalse(child.isDisposed)
                emitter.onNext(workflow("success"))
                emitter.onComplete()
            }
        }
        assertTrue(child.isDisposed)
    }

    test("a same-ID lookup inside a map stays independent") {
        assertIndependentLookup { lookup ->
            Observable.just(workflow("success")).map {
                lookup.test().assertResult(workflow("running"))
                it
            }
        }
    }

    test("a same-ID lookup stays independent when flatMap shares a disposable across inner sources") {
        assertIndependentLookup { lookup ->
            Observable.range(1, 3).flatMap { index ->
                if (index < 3) Observable.never() else Observable.defer {
                    lookup.test().assertResult(workflow("running"))
                    Observable.just(workflow("success"))
                }
            }.take(1)
        }
    }

    test("retry preserves the poll on each attempt and leaves a redirected lookup independent") {
        val scheduler = TestScheduler()
        val conditions = mutableListOf<String?>()
        val service = object : CircleCIAPIClientV2 by MockCircleCIAPIClientV2() {
            override fun getWorkflowById(workflowId: String) = Observable.defer {
                conditions.add(pollStopCondition.get()?.workflowId)
                if (conditions.size == 1) Observable.error(IllegalStateException("Retry"))
                else Observable.just(workflow("success"))
            }
        }
        val client = PollingV2Client(service, asynchronous = true)
        val decorated = object : CircleCIAPIClientV2 by client {
            override fun getWorkflowById(workflowId: String) =
                client.getWorkflowById(workflowId.lowercase()).retry(1)
        }
        listOf("workflow-id", "WORKFLOW-ID").forEach { id ->
            val result = decorated.waitForWorkflow(id, 1.seconds, 5.seconds, scheduler, scheduler).test()
            scheduler.triggerActions()
            result.assertResult(workflow("success"))
        }
        assertEquals(listOf("workflow-id", "workflow-id", null), conditions)
    }

    test("a delayed retry keeps its deadline while a separate subscription in the error callback does not") {
        val scheduler = TestScheduler()
        val first = PublishSubject.create<Workflow>()
        val conditions = mutableListOf<String?>()
        val service = object : CircleCIAPIClientV2 by MockCircleCIAPIClientV2() {
            override fun getWorkflowById(workflowId: String) = Observable.defer {
                conditions.add(pollStopCondition.get()?.workflowId)
                if (conditions.size == 1) first else Observable.just(workflow("success"))
            }
        }
        val client = PollingV2Client(service, asynchronous = true)
        val decorated = object : CircleCIAPIClientV2 by client {
            override fun getWorkflowById(workflowId: String) = client.getWorkflowById(workflowId).retry(1) {
                client.getWorkflowById(workflowId).test().assertResult(workflow("success"))
                true
            }
        }
        val result = decorated.waitForWorkflow("workflow-id", 1.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.triggerActions()
        first.onError(IllegalStateException("Retry"))
        scheduler.triggerActions()
        result.assertResult(workflow("success"))
        assertEquals(listOf("workflow-id", null, "workflow-id"), conditions)
    }

    fun assertSynchronousLookup(
        cancellation: TestScheduler? = null,
        wrapEmitter: Boolean = false,
        decorate: (Observable<Workflow>) -> Observable<Workflow> = { it },
        subscribeIndependent: (Observable<Workflow>, ObservableEmitter<Workflow>, TestObserver<Workflow>) -> Unit
    ) {
        val busy = CountDownLatch(SYNCHRONOUS_POLL_LIMIT)
        val releaseFirst = CountDownLatch(1)
        val releaseOthers = CountDownLatch(1)
        repeat(SYNCHRONOUS_POLL_LIMIT) { index ->
            synchronousPollScheduler.scheduleDirect {
                busy.countDown()
                val release = if (index == 0) releaseFirst else releaseOthers
                release.await(10, SECONDS)
            }
        }
        val independent = TestObserver<Workflow>()
        val service = WorkflowPollingClient(Observable.just(workflow("success")))
        val client = PollingV2Client(service, asynchronous = false)
        val decorated = object : CircleCIAPIClientV2 by client {
            override fun getWorkflowById(workflowId: String) = decorate(Observable.create<Workflow> { emitter ->
                val lookup = client.getWorkflowById(workflowId)
                val forwarded = cancellation?.let { lookup.unsubscribeOn(it) } ?: lookup
                if (wrapEmitter) {
                    val target = listOf(emitter)
                    emitter.setDisposable(forwarded.subscribe(
                        { target.single().onNext(it) },
                        { target.single().onError(it) },
                        { target.single().onComplete() }
                    ))
                } else {
                    emitter.setDisposable(forwarded.subscribe(emitter::onNext, emitter::onError, emitter::onComplete))
                }
                subscribeIndependent(lookup, emitter, independent)
            })
        }
        val clock = TestScheduler()
        val timer = TestScheduler()
        try {
            assertTrue(busy.await(5, SECONDS))
            val result = decorated.waitForWorkflow(
                "workflow-id", 1.seconds, 1.seconds, Schedulers.trampoline(), timer, nanoTime = { clock.now(NANOSECONDS) }
            ).test()
            assertTrue(service.requestedIds.isEmpty())
            clock.advanceTimeBy(1, SECONDS)
            releaseFirst.countDown()
            independent.awaitDone(5, SECONDS).assertResult(workflow("success"))
            timer.advanceTimeBy(1, SECONDS)
            result.assertFailure(TimeoutException::class.java)
            assertEquals(listOf("workflow-id"), service.requestedIds)
        } finally {
            releaseFirst.countDown()
            cancellation?.triggerActions()
            releaseOthers.countDown()
            independent.dispose()
        }
    }

    fun monitorEmitter(lookup: Observable<Workflow>, emitter: ObservableEmitter<Workflow>, independent: TestObserver<Workflow>) {
        independent.onSubscribe(lookup.subscribe({
            assertTrue(emitter.isDisposed)
            independent.onNext(it)
        }, independent::onError, independent::onComplete))
    }

    test("create queues synchronous lookups and skips only the expired forwarded subscription") {
        assertSynchronousLookup { lookup, _, independent -> lookup.subscribe(independent) }
    }

    test("delayed disposal skips the expired synchronous lookup while its monitor completes") {
        assertSynchronousLookup(TestScheduler(), subscribeIndependent = ::monitorEmitter)
    }

    test("a wrapped emitter skips an expired synchronous lookup before unsubscribeOn runs") {
        assertSynchronousLookup(TestScheduler(), wrapEmitter = true, subscribeIndependent = ::monitorEmitter)
    }

    test("hide around a synchronous decorator preserves the forwarded deadline") {
        assertSynchronousLookup(TestScheduler(), decorate = { it.hide() }, subscribeIndependent = ::monitorEmitter)
    }

    test("zipWith queues synchronous lookups and skips only the expired forwarded subscription") {
        assertSynchronousLookup(
            decorate = { it.zipWith(Observable.just(Unit)) { workflow, _ -> workflow } },
            subscribeIndependent = ::monitorEmitter
        )
    }

    test("retry around a synchronous decorator preserves the forwarded deadline") {
        assertSynchronousLookup(TestScheduler(), decorate = { it.retry(1) }, subscribeIndependent = ::monitorEmitter)
    }

    test("a synchronous lookup that monitors the expired emitter still completes") {
        assertSynchronousLookup(subscribeIndependent = ::monitorEmitter)
    }

    test("a non-atomic emitter cancels only the expired synchronous lookup") {
        class WrappedEmitter<T : Any>(emitter: ObservableEmitter<T>, private val upstream: Disposable) :
            ObservableEmitter<T> by emitter, Disposable {
            override fun dispose() = upstream.dispose()
            override fun isDisposed() = upstream.isDisposed
        }

        fun <T : Any> wrap(observer: Observer<T>) = object : Observer<T> by observer {
            override fun onSubscribe(d: Disposable) {
                observer.onSubscribe(WrappedEmitter(d as ObservableEmitter<*>, d))
            }
        }
        assertSynchronousLookup(decorate = { it.lift { downstream -> wrap(downstream) } }, subscribeIndependent = ::monitorEmitter)
    }

    test("a non-disposable observer monitoring the expired emitter still receives its independent lookup") {
        assertSynchronousLookup { lookup, emitter, independent ->
            lookup.subscribe(object : Observer<Workflow> by independent {
                override fun onNext(value: Workflow) {
                    assertTrue(emitter.isDisposed)
                    independent.onNext(value)
                }
            })
        }
    }

    test("a workflow deadline ignores untagged calls, other endpoints and other workflow IDs") {
        val condition = PollStopCondition({ true }, "workflow-id")
        val service = CircleCIAPIClientV2::class.java
        val client = MockCircleCIAPIClientV2()
        val request = Request.Builder().url("https://localhost/").build()
        val user = Invocation.of(service, client, service.getMethod("getMe"), emptyList<Any>())
        val lookup = service.getMethod("getWorkflowById", String::class.java)
        val workflow = Invocation.of(service, client, lookup, listOf("other"))
        assertFalse(condition.matches(request))
        listOf(user, workflow).forEach { invocation ->
            assertFalse(condition.matches(request.newBuilder().tag(Invocation::class.java, invocation).build()))
        }
    }

    test("waits for each request to complete and polls through nonterminal statuses") {
        val scheduler = TestScheduler()
        val first = PublishSubject.create<Workflow>()
        val pending = listOf("running", "on_hold", "failing", "future_status")
        val finished = workflow("failed").copy(stoppedAt = "2026-12-10T00:01:00Z")
        val client = WorkflowPollingClient(first, *pending.map { Observable.just(workflow(it)) }.toTypedArray(),
            Observable.just(finished))
        val wait = client.waitForWorkflow("workflow-id", 2.seconds, 20.seconds, scheduler, scheduler)
        assertTrue(client.requestedIds.isEmpty())
        val result = wait.test()

        scheduler.advanceTimeBy(5, SECONDS)
        first.onNext(workflow("queued"))
        scheduler.advanceTimeBy(1, SECONDS)
        assertEquals(listOf("workflow-id"), client.requestedIds)
        result.assertEmpty()

        first.onComplete()
        scheduler.advanceTimeBy(9, SECONDS)
        result.assertEmpty()
        assertEquals(5, client.requestedIds.size)
        scheduler.advanceTimeBy(1, SECONDS)
        result.assertResult(finished)
        scheduler.advanceTimeBy(30, SECONDS)
        assertEquals(List(6) { "workflow-id" }, client.requestedIds)
    }

    listOf("success", "failed", "canceled", "error", "unauthorized", "not_run").forEach { status ->
        test("returns the first $status workflow snapshot") {
            val scheduler = TestScheduler()
            val finished = workflow(status)
            val client = WorkflowPollingClient(Observable.just(finished))
            val result = client.waitForWorkflow("workflow-id", 2.seconds, 5.seconds, scheduler, scheduler).test()
            scheduler.advanceTimeBy(10, SECONDS)
            result.assertResult(finished)
            assertEquals(1, client.requestedIds.size)
        }
    }

    test("times out and disposes an active request after an unknown status") {
        val scheduler = TestScheduler()
        val active = PublishSubject.create<Workflow>()
        val client = WorkflowPollingClient(Observable.just(workflow("future_status")), active)
        val result = client.waitForWorkflow("workflow-id", 2.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.advanceTimeBy(4, SECONDS)
        assertTrue(active.hasObservers())
        result.assertEmpty()
        scheduler.advanceTimeBy(1, SECONDS)
        result.assertFailure(TimeoutException::class.java)
        assertFalse(active.hasObservers())
        scheduler.advanceTimeBy(10, SECONDS)
        assertEquals(2, client.requestedIds.size)
    }

    test("disposal during the interval prevents the next request") {
        val scheduler = TestScheduler()
        val client = WorkflowPollingClient(Observable.just(workflow("on_hold")))
        val result = client.waitForWorkflow("workflow-id", 2.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.triggerActions()
        result.dispose()
        scheduler.advanceTimeBy(10, SECONDS)
        result.assertEmpty()
        assertEquals(1, client.requestedIds.size)
    }

    test("forwards a request error without polling again") {
        val scheduler = TestScheduler()
        val error = IllegalStateException("Request failed")
        val client = WorkflowPollingClient(Observable.error(error))
        val result = client.waitForWorkflow("workflow-id", 2.seconds, 5.seconds, scheduler, scheduler).test()
        scheduler.advanceTimeBy(10, SECONDS)
        result.assertError(error)
        assertEquals(1, client.requestedIds.size)
    }
})

private class WorkflowPollingClient(vararg responses: Observable<Workflow>) :
    CircleCIAPIClientV2 by MockCircleCIAPIClientV2() {
    private val pending = responses.iterator()
    val requestedIds = mutableListOf<String>()

    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        requestedIds.add(workflowId)
        return pending.next()
    }
}

private fun workflow(status: String) = Workflow(
    "workflow-id", "release", "gh/org/repo", status, "2026-12-10T00:00:00Z",
    null, null, null, "user-id", null, null, null
)

private class OperatorWithStaticDisposable(val upstream: Disposable) {
    companion object {
        @JvmField val sentinel = Disposable.disposed()
    }
}
