package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.MaybeObserver
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.core.SingleObserver
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.functions.Action
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Request
import org.reactivestreams.Subscriber
import org.reactivestreams.Subscription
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
            val poll = WorkflowPoll(PollStopCondition(pollingStopped, workflowId), observer)
            poll.subscribe(lookup)
        }
    }

private val currentPoll = ThreadLocal<WorkflowPoll>()

// Track only the onSubscribe call that reaches the poll, even when an operator
// replaces the disposable. A nested lookup gets its own callback.
private val onForwarded = ThreadLocal<(WorkflowPoll) -> Unit>()

private fun Observer<*>.announce(subscription: Disposable): WorkflowPoll? {
    var forwarded: WorkflowPoll? = null
    val poll = currentPoll.get() ?: run {
        onSubscribe(subscription)
        return null
    }
    onForwarded.scoped({ if (it === poll) forwarded = it }) { onSubscribe(subscription) }
    return forwarded
}

private fun <T> ThreadLocal<T>.scoped(value: T, action: () -> Unit) {
    val previous = get()
    set(value)
    try {
        action()
    } finally {
        if (previous == null) remove() else set(previous)
    }
}

private class WorkflowPoll(
    val condition: PollStopCondition,
    private val downstream: Observer<in Workflow>
) : Observer<Workflow> {
    var root: Disposable? = null
        private set

    fun subscribe(lookup: Observable<Workflow>) {
        scoped { lookup.subscribe(this) }
    }

    override fun onSubscribe(d: Disposable) {
        onForwarded.get()?.invoke(this)
        root = d
        downstream.onSubscribe(d)
    }

    override fun onNext(value: Workflow) = downstream.onNext(value)
    override fun onError(e: Throwable) = downstream.onError(e)
    override fun onComplete() = downstream.onComplete()

    fun hasEmitter(workflowId: String): Boolean =
        condition.workflowId == workflowId && root?.upstreams()?.any { it is ObservableEmitter<*> } == true

    fun scoped(action: () -> Unit) = currentPoll.scoped(this, action)
}

// retry and subscribeOn announce their own disposable before the lookup starts.
// In that case, check both observer forwarding and cancellation ownership.
private fun Observer<*>.downstreamPoll(): WorkflowPoll? =
    traverse { current ->
        when (current) {
            is Consumer<*> -> current.fields { true }.filterIsInstance<ObservableEmitter<*>>()
            else -> current.fields {
                Observer::class.java.isAssignableFrom(it) || SingleObserver::class.java.isAssignableFrom(it) ||
                    MaybeObserver::class.java.isAssignableFrom(it) || Subscriber::class.java.isAssignableFrom(it) ||
                    it.coordinates(current) ||
                    // serialize() wraps the original emitter that holds the downstream observer.
                    (current is ObservableEmitter<*> && ObservableEmitter::class.java.isAssignableFrom(it))
            }.ifEmpty {
                // Operator callbacks such as doOnSubscribe can capture the emitter for monitoring.
                current.fields { it == Consumer::class.java }
            }
        }
    }.filterIsInstance<WorkflowPoll>().firstOrNull()

// zip routes each inner observer through a coordinator that holds the observer array.
private fun Class<*>.coordinates(observer: Any): Boolean =
    observer is Observer<*> && Disposable::class.java.isAssignableFrom(this) &&
        declaredFields.any { it.type.componentType == observer.javaClass }

// Follow cancellation separately from observer references. A callback can refer
// to the poll for logging without handing its subscription to the poll.
private fun Disposable.upstreams(): Sequence<Any> = traverse { current ->
    when (current) {
        is CompositeDisposable -> current.children().asSequence()
        is SerialDisposable -> sequenceOf(current.get()).filterNotNull()
        is Array<*> -> current.asSequence().filterNotNull()
        else -> current.upstreamFields()
    }
}

private fun Any.traverse(children: (Any) -> Sequence<Any>): Sequence<Any> = sequence {
    val visited = IdentityHashMap<Any, Boolean>()
    val pending = ArrayDeque<Any>()
    pending.add(this@traverse)
    while (pending.isNotEmpty()) {
        val current = pending.removeLast()
        if (visited.put(current, true) != null) continue
        yield(current)
        children(current).forEach(pending::add)
    }
}

private fun Sequence<Any>.owns(subscription: Disposable): Boolean = any { it === subscription }

// RxJava exposes no iterator. Snapshot the OpenHashSet under the composite's
// lock so clear/dispose cannot race the copy, then traverse each child unlocked.
private fun CompositeDisposable.children(): List<Disposable> = synchronized(this) {
    fields { !it.isPrimitive }
        .flatMap { storage -> storage.fields { it.isArray } }
        .filterIsInstance<Array<*>>()
        .flatMap { it.asSequence() }
        .filterIsInstance<Disposable>()
        .toList()
}

// Operators can hold a disposable directly, inside an atomic reference
// (switchMap), or in an array of inner observers (flatMap and zip).
private fun Any.upstreamFields(): Sequence<Any> = sequence {
    // For Kotlin's "Disposable by delegate", only the delegate receives dispose().
    // Other disposable properties can be independent subscriptions kept for monitoring.
    val delegate = this@upstreamFields.javaClass.declaredFields.singleOrNull {
        it.isSynthetic && it.name.startsWith("\$\$delegate_") && it.type == Disposable::class.java
    }
    delegate?.readFrom(this@upstreamFields)?.let {
        yield(it)
        return@sequence
    }
    if (this@upstreamFields is AtomicReference<*>) get()?.let { yield(it) }
    // A disposal action can capture its resources as a list instead of individual fields.
    if (this@upstreamFields is Action) {
        yieldAll(this@upstreamFields.fields { List::class.java.isAssignableFrom(it) }
            .filterIsInstance<List<*>>()
            .flatMap { it.filterIsInstance<Disposable>() })
    }
    yieldAll(this@upstreamFields.fields { type ->
        Disposable::class.java.isAssignableFrom(type) || Subscription::class.java.isAssignableFrom(type) ||
            type == AtomicReference::class.java ||
            type.isArray && Observer::class.java.isAssignableFrom(type.componentType)
    })
}

internal fun Any.fields(accept: (Class<*>) -> Boolean): Sequence<Any> =
    generateSequence<Class<*>>(javaClass) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }
        .filterNot { Modifier.isStatic(it.modifiers) }
        .filter { accept(it.type) }
        .mapNotNull { it.readFrom(this) }

private fun Field.readFrom(instance: Any): Any? = if (trySetAccessible()) get(instance) else null

private fun PollStopCondition.emitterDeadline(chain: Sequence<Any>, subscription: Disposable): PollStopCondition? {
    if (chain.none { it is ObservableEmitter<*> }) return null
    // create can attach the disposable only after subscribe returns. Recheck
    // ownership when a worker or the async queue admits the request.
    return PollStopCondition({ isStopped() && chain.owns(subscription) }, workflowId)
}

internal class PollingV2Client(
    private val delegate: CircleCIAPIClientV2,
    private val asynchronous: Boolean
) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        val lookup = Observable.unsafeCreate<Workflow> { observer ->
            val subscription = SerialDisposable()
            val forwarded = observer.announce(subscription)
            val candidate = (forwarded ?: observer.downstreamPoll())
                ?.takeIf { it.condition.workflowId == workflowId }
            val chain = candidate?.root?.upstreams()
            val poll = candidate?.takeIf { it === forwarded || chain?.owns(subscription) == true }
            val condition = poll?.condition ?: chain?.let { candidate.condition.emitterDeadline(it, subscription) }
            val request = Observable.defer { delegate.getWorkflowById(workflowId) }
            val upstream = WorkflowSubscription(observer, subscription, poll)
            when {
                // A synchronous lookup inside create must still leave the subscribing
                // thread free to attach the forwarded disposable before the deadline.
                condition == null && !asynchronous && currentPoll.get()?.hasEmitter(workflowId) == true ->
                    request.subscribeOn(synchronousPollScheduler).subscribe(upstream)
                condition == null -> request.subscribe(upstream)
                asynchronous && poll != null -> withPollStopCondition(condition) { request.subscribe(upstream) }
                asynchronous -> Observable.defer {
                    val source = delegate.getWorkflowById(workflowId)
                    if (source !is AsyncCallSource) source else Observable.unsafeCreate { target ->
                        withPollStopCondition(condition) { source.subscribe(target) }
                    }
                }.subscribe(upstream)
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
