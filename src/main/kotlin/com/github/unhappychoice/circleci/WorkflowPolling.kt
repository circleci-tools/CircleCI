package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.MaybeObserver
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.core.SingleObserver
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.CompletableSubject
import okhttp3.Request
import org.reactivestreams.Subscriber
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

    private val registered = CompletableSubject.create()

    fun subscribe(lookup: Observable<Workflow>) {
        try {
            scoped { lookup.subscribe(this) }
        } finally {
            registered.onComplete()
        }
    }

    // create can attach the returned disposable only after the inner subscribe returns.
    fun afterRegistration(request: Observable<Workflow>): Observable<Workflow> = registered.andThen(request)

    override fun onSubscribe(d: Disposable) {
        onForwarded.get()?.invoke(this)
        root = d
        downstream.onSubscribe(d)
    }

    override fun onNext(value: Workflow) = downstream.onNext(value)
    override fun onError(e: Throwable) = downstream.onError(e)
    override fun onComplete() = downstream.onComplete()

    fun hasEmitter(workflowId: String): Boolean =
        condition.workflowId == workflowId && root is ObservableEmitter<*>

    fun emitterDeadline(emitter: Disposable, forwarded: Disposable?, subscription: Disposable): PollStopCondition {
        // At expiry let the emitter cancel its resources, then check which lookup it disposed.
        return PollStopCondition(condition.isStopped, condition.workflowId) {
            synchronized(this) { emitter.dispose() }
            // unsubscribeOn can leave the transport subscribed after the emitter's observer is disposed.
            subscription.isDisposed || forwarded?.isDisposed == true
        }
    }

    fun scoped(action: () -> Unit) = currentPoll.scoped(this, action)
}

// retry and subscribeOn announce their own disposable first. A reference to
// their observer can be for monitoring only. Check that onSubscribe actually
// replaced the upstream of the nearest such operator, including on retries.
private class ForwardingPath(
    val poll: WorkflowPoll,
    val emitter: Disposable? = null,
    private val upstream: AtomicReference<*>? = null,
    val forwarded: Disposable? = null
) {
    private val previous = upstream?.get()

    fun deadline(subscription: Disposable): PollStopCondition =
        emitter?.let { poll.emitterDeadline(it, forwarded, subscription) } ?: poll.condition

    fun acceptedSubscription(): Boolean = emitter != null || upstream?.get() !== previous

    fun through(observer: Any, slot: AtomicReference<*>?, ownsSubscription: Boolean): ForwardingPath {
        // An inner operator may already own the outer operator's subscription.
        val next = when {
            previous === observer || previous === slot && slot != null -> slot
            upstream == null && ownsSubscription -> slot
            else -> upstream
        }
        val target = forwarded ?: if (emitter != null && observer is Observer<*>) observer as? Disposable else null
        return ForwardingPath(poll, emitter ?: observer.emitter(), next, target)
    }
}

// An independent retry also updates its own slot. Only follow a slot held by
// the downstream operator, directly or among its active inner observers.
private fun Any.ownsSubscription(observer: Any, slot: AtomicReference<*>): Boolean =
    references().any { reference ->
        val active = if (reference is AtomicReference<*>) reference.get() else reference
        reference === slot || reference === observer || active === observer ||
            active is Array<*> && active.any { it === observer }
    }

private fun Any.upstreamSlot(): AtomicReference<*>? =
    javaClass.declaredFields.firstOrNull {
        it.name == "upstream" && AtomicReference::class.java.isAssignableFrom(it.type) &&
            it.isReadableInstanceField()
    }?.get(this) as? AtomicReference<*>
        // Inner observers of flatMap and switchMap store the subscription in themselves.
        ?: (this as? AtomicReference<*>)

private fun Observer<*>.forwardingPath(): ForwardingPath? {
    val visited = IdentityHashMap<Any, Boolean>()
    fun find(current: Any): ForwardingPath? {
        if (visited.put(current, true) != null) return null
        val references = current.references().toList()
        val poll = references.filterIsInstance<WorkflowPoll>().firstOrNull()
        if (poll != null) {
            if (current !== poll.root && references.none { it === poll.root }) return null
            return ForwardingPath(poll, current.emitter(), current.upstreamSlot())
        }
        // concatMap sends values to a serialized observer but its parent owns the inner subscription.
        val slot = current.upstreamSlot()
        val (owners, others) = references.filter { it.isDownstream() }.partition {
            slot != null && it.ownsSubscription(current, slot)
        }
        return owners.firstNotNullOfOrNull { find(it)?.through(current, slot, ownsSubscription = true) }
            ?: others.firstNotNullOfOrNull { find(it)?.through(current, slot, ownsSubscription = false) }
    }
    return find(this)
}

private fun Any.emitter(): Disposable? = (this as? Disposable)?.takeIf { it is ObservableEmitter<*> }

private fun Any.isDownstream(): Boolean =
    this is Observer<*> || this is SingleObserver<*> || this is MaybeObserver<*> ||
        this is Subscriber<*> || this is ObservableEmitter<*> || this is Consumer<*> ||
        // zip routes each inner observer through a disposable coordinator.
        this is Disposable && references().any { it is Observer<*> }

private fun Field.isReadableInstanceField(): Boolean = !Modifier.isStatic(modifiers) && trySetAccessible()

internal fun Any.references(): Sequence<Any> =
    generateSequence<Class<*>>(javaClass) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }
        .filter { it.isReadableInstanceField() }
        .mapNotNull { it.get(this) }

internal class PollingV2Client(
    private val delegate: CircleCIAPIClientV2,
    private val asynchronous: Boolean
) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        val lookup = Observable.unsafeCreate<Workflow> { observer ->
            val subscription = SerialDisposable()
            val candidate = observer.forwardingPath()
            val forwarded = observer.announce(subscription)
            val path = (forwarded?.let(::ForwardingPath) ?: candidate?.takeIf { it.acceptedSubscription() })
                ?.takeIf { it.poll.condition.workflowId == workflowId }
            val poll = path?.takeIf { it.emitter == null }?.poll
            val request = Observable.defer { delegate.getWorkflowById(workflowId) }
            val upstream = WorkflowSubscription(observer, subscription, poll)
            when {
                // A synchronous lookup inside create must still leave the subscribing
                // thread free to attach the forwarded disposable before the deadline.
                path == null && !asynchronous && currentPoll.get()?.hasEmitter(workflowId) == true ->
                    request.subscribeOn(synchronousPollScheduler).subscribe(upstream)
                path == null -> request.subscribe(upstream)
                asynchronous && poll != null -> withPollStopCondition(poll.condition) { request.subscribe(upstream) }
                asynchronous -> Observable.defer {
                    val source = delegate.getWorkflowById(workflowId)
                    if (source !is AsyncCallSource) source else {
                        val condition = path.deadline(subscription)
                        path.poll.afterRegistration(Observable.unsafeCreate { target ->
                            withPollStopCondition(condition) { source.subscribe(target) }
                        })
                    }
                }.subscribe(upstream)
                else -> {
                    val condition = path.deadline(subscription)
                    val scheduled = Observable.defer {
                        if (condition.isStopped() && condition.cancelOnExpiry?.invoke() != false) Observable.never() else request
                    }.subscribeOn(synchronousPollScheduler)
                    (if (poll == null) path.poll.afterRegistration(scheduled) else scheduled).subscribe(upstream)
                }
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
