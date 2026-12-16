package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Request
import retrofit2.Invocation
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

/**
 * Polls [CircleCIAPIClientV2.getWorkflowById] on subscription and returns the first terminal snapshot.
 * The first poll is scheduled immediately and subsequent polls wait [pollInterval] after completion.
 * Both durations must be positive and finite. [timeout] includes queueing and requests.
 * Synchronous workflow and run polls share up to eight request workers across clients.
 * Unknown nonblank statuses continue polling until a known terminal status or the deadline.
 * A response with a missing, null, or blank status emits an [IllegalStateException].
 * A timeout emits a [TimeoutException]. Request errors are forwarded and disposing stops polling.
 */
fun CircleCIAPIClientV2.waitForWorkflow(workflowId: String, pollInterval: Duration, timeout: Duration): Single<Workflow> =
    waitForWorkflow(
        workflowId, pollInterval, timeout,
        Schedulers.io(), pollTimerScheduler, timeoutScheduler = Schedulers.io(), notifyScheduler = Schedulers.io(),
        nanoTime = System::nanoTime
    )

internal fun CircleCIAPIClientV2.waitForWorkflow(
    workflowId: String,
    pollInterval: Duration,
    timeout: Duration,
    requestScheduler: Scheduler,
    timerScheduler: Scheduler,
    timeoutScheduler: Scheduler = requestScheduler,
    notifyScheduler: Scheduler = requestScheduler,
    nanoTime: () -> Long = { timerScheduler.now(NANOSECONDS) }
): Single<Workflow> = pollUntilTerminal(
    pollInterval, timeout, requestScheduler, timerScheduler, timeoutScheduler, notifyScheduler, nanoTime,
    timeoutError = { TimeoutException("Workflow $workflowId did not finish within $timeout") },
    request = { pollingStopped -> workflowLookup(workflowId, pollingStopped) }
) { workflow ->
    val status: String? = workflow.status
    check(!status.isNullOrBlank()) { "Workflow $workflowId response must contain a non-blank status" }
    status in terminalWorkflowStatuses
}

private fun CircleCIAPIClientV2.workflowLookup(workflowId: String, pollingStopped: () -> Boolean): Observable<Workflow> =
    getWorkflowById(workflowId).let { lookup ->
        Observable.unsafeCreate { observer ->
            val poll = WorkflowPoll(PollStopCondition(pollingStopped, workflowId))
            poll.scoped { lookup.doOnSubscribe { poll.forwarded = it }.subscribe(observer) }
        }
    }

private val currentPoll = ThreadLocal<WorkflowPoll>()

private class WorkflowPoll(val condition: PollStopCondition) {
    var forwarded: Disposable? = null

    fun scoped(action: () -> Unit) {
        val previous = currentPoll.get()
        currentPoll.set(this)
        try {
            action()
        } finally {
            if (previous == null) currentPoll.remove() else currentPoll.set(previous)
        }
    }
}

private fun Observer<*>.subscribeWorkflow(workflowId: String, subscription: Disposable): WorkflowPoll? {
    val poll = currentPoll.get()?.takeIf { it.condition.workflowId == workflowId }
    val announced = poll?.forwarded
    onSubscribe(subscription)
    if (announced == null) return poll?.takeIf { it.forwarded != null }
    return poll.takeIf { announced.forwards(subscription) }
}

private fun Disposable.forwards(subscription: Disposable): Boolean {
    val visited = IdentityHashMap<Disposable, Boolean>()
    val pending = ArrayDeque<Disposable>()
    pending.add(this)
    while (pending.isNotEmpty()) {
        val current = pending.removeLast()
        if (current === subscription) return true
        if (visited.put(current, true) == null) pending.addAll(current.upstreamDisposables())
    }
    return false
}

// subscribeOn stores the scheduled task in the inherited reference and the subscription in a separate field.
private fun Disposable.upstreamDisposables(): List<Disposable> {
    if (!javaClass.name.startsWith("io.reactivex.rxjava3.internal.")) return emptyList()
    val referenced = (this as? AtomicReference<*>)?.get() as? Disposable
    return listOfNotNull(referenced) + generateSequence<Class<*>>(javaClass) { it.superclass }
        .takeWhile { it.name.startsWith("io.reactivex.rxjava3.internal.") }
        .flatMap { it.declaredFields.asSequence() }
        .filterNot { Modifier.isStatic(it.modifiers) }
        .flatMap { it.subscriptions(this) }
}

internal fun Field.subscriptions(receiver: Disposable): List<Disposable> = when (type) {
    Disposable::class.java -> listOfNotNull(readIfAccessible(receiver) as? Disposable)
    AtomicReference::class.java -> when (val value = (readIfAccessible(receiver) as? AtomicReference<*>)?.get()) {
        is Disposable -> listOf(value)
        is Array<*> -> value.mapNotNull { (it as? AtomicReference<*>)?.get() as? Disposable }
        else -> emptyList()
    }
    else -> observerSubscriptions(receiver)
}

// ZipCoordinator stores its observers directly in an array, each with an atomic upstream.
private fun Field.observerSubscriptions(receiver: Disposable): List<Disposable> {
    val component = type.componentType ?: return emptyList()
    if (!Observer::class.java.isAssignableFrom(component)) return emptyList()
    val upstream = component.declaredFields.firstOrNull {
        it.name == "upstream" && it.type == AtomicReference::class.java && !Modifier.isStatic(it.modifiers)
    } ?: return emptyList()
    val observers = readIfAccessible(receiver) as? Array<*> ?: return emptyList()
    return observers.filterNotNull().mapNotNull {
        (upstream.readIfAccessible(it) as? AtomicReference<*>)?.get() as? Disposable
    }
}

internal fun Field.readIfAccessible(receiver: Any): Any? =
    if (trySetAccessible()) get(receiver) else null

internal class PollingV2Client(
    private val delegate: CircleCIAPIClientV2,
    private val asynchronous: Boolean
) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        val lookup = Observable.unsafeCreate<Workflow> { observer ->
            val subscription = SerialDisposable()
            val poll = observer.subscribeWorkflow(workflowId, subscription)
            val condition = poll?.condition
            val request = Observable.defer { delegate.getWorkflowById(workflowId) }
            val upstream = WorkflowSubscription(observer, subscription, poll)
            when {
                condition == null -> request.subscribe(upstream)
                asynchronous -> withPollStopCondition(condition) { request.subscribe(upstream) }
                else -> Observable.defer {
                    if (condition.isStopped()) Observable.never() else request
                }.subscribeOn(synchronousPollScheduler).subscribe(upstream)
            }
        }
        return if (asynchronous) AsyncObservable(lookup) else lookup
    }
}

private class WorkflowSubscription<T : Any>(
    private val downstream: Observer<T>,
    private val subscription: SerialDisposable,
    private val poll: WorkflowPoll?
) : Observer<T> by downstream {
    override fun onSubscribe(d: Disposable) {
        subscription.set(d)
    }

    override fun onError(e: Throwable) {
        if (poll == null) downstream.onError(e) else poll.scoped { downstream.onError(e) }
    }
}

internal fun PollStopCondition.matches(request: Request): Boolean {
    if (workflowId == null) return true
    val invocation = request.tag(Invocation::class.java) ?: return false
    return invocation.method() == workflowLookupMethod && invocation.arguments().singleOrNull() == workflowId
}

private val terminalWorkflowStatuses = setOf("success", "failed", "canceled", "error", "unauthorized", "not_run")

private val workflowLookupMethod = CircleCIAPIClientV2::class.java.getMethod("getWorkflowById", String::class.java)
