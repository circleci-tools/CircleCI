package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.observers.TestObserver
import io.reactivex.rxjava3.schedulers.TestScheduler
import io.reactivex.rxjava3.subjects.PublishSubject
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.Invocation
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds

object WorkflowPollingSpec : Spek({
    test("an inaccessible field ends the upstream search without exposing its value") {
        val reference = AtomicReference("hidden")
        val field = reference.javaClass.getDeclaredField("value")
        assertNull(field.readIfAccessible(reference))
    }

    test("upstream discovery ignores missing subscriptions and unrelated atomic values") {
        val receiver = object : Disposable by Disposable.empty() {
            val upstream: Disposable? = null
            var observers: AtomicReference<Any>? = null
        }
        val upstream = receiver.javaClass.getDeclaredField("upstream")
        val observers = receiver.javaClass.getDeclaredField("observers")
        assertTrue(upstream.subscriptions(receiver).isEmpty())
        assertTrue(observers.subscriptions(receiver).isEmpty())

        receiver.observers = AtomicReference("unrelated")
        assertTrue(observers.subscriptions(receiver).isEmpty())
        val active = Disposable.empty()
        receiver.observers = AtomicReference(arrayOf(null, AtomicReference<Disposable>(), AtomicReference(active)))
        assertEquals(listOf(active), observers.subscriptions(receiver))
    }

    test("upstream discovery ignores unrelated arrays and observers without an instance atomic upstream") {
        val receiver = object : Disposable by Disposable.empty() {
            val values = arrayOf(Disposable.empty())
            val direct = arrayOf(DirectObserver())
            val shared = arrayOf(SharedObserver())
        }
        listOf("values", "direct", "shared").forEach { name ->
            assertTrue(receiver.javaClass.getDeclaredField(name).subscriptions(receiver).isEmpty(), name)
        }
    }

    test("upstream discovery returns only active subscriptions from a partially initialized observer array") {
        val receiver = object : Disposable by Disposable.empty() {
            var observers: Array<AtomicObserver?>? = null
        }
        val field = receiver.javaClass.getDeclaredField("observers")
        assertTrue(field.subscriptions(receiver).isEmpty())

        val active = Disposable.empty()
        receiver.observers = arrayOf(null, AtomicObserver(null), AtomicObserver(AtomicReference(active)))
        assertEquals(listOf(active), field.subscriptions(receiver))
    }

    fun assertIndependentLookup(decorate: (Observable<Workflow>) -> Observable<Workflow>) {
        val scheduler = TestScheduler()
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

    test("a same-ID lookup inside a map with no declared upstream stays independent") {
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

private class AtomicObserver(val upstream: AtomicReference<Disposable>?) : Observer<Workflow> by TestObserver<Workflow>()

private class DirectObserver : Observer<Workflow> by TestObserver<Workflow>() {
    val upstream = Disposable.empty()
}

private class SharedObserver : Observer<Workflow> by TestObserver<Workflow>() {
    companion object {
        val upstream = AtomicReference(Disposable.empty())
    }
}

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
