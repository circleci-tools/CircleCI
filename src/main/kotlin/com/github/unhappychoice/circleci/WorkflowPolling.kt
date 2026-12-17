package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Completable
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
import io.reactivex.rxjava3.internal.disposables.CancellableDisposable
import io.reactivex.rxjava3.internal.disposables.SequentialDisposable
import io.reactivex.rxjava3.internal.functions.Functions
import io.reactivex.rxjava3.internal.observers.BlockingBaseObserver
import io.reactivex.rxjava3.internal.observers.BlockingMultiObserver
import io.reactivex.rxjava3.internal.observers.DisposableLambdaObserver
import io.reactivex.rxjava3.internal.observers.LambdaObserver
import io.reactivex.rxjava3.internal.operators.observable.ObservableSubscribeOn
import io.reactivex.rxjava3.internal.operators.observable.ObservableUnsubscribeOn
import io.reactivex.rxjava3.internal.util.OpenHashSet
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.CompletableSubject
import okhttp3.Request
import org.reactivestreams.Subscriber
import retrofit2.Invocation
import java.lang.reflect.ParameterizedType
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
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
    Observable.defer {
        // A decorator can defer getWorkflowById itself to another scheduler.
        val id = String(workflowId.toCharArray())
        val lookup = getWorkflowById(id)
        Observable.unsafeCreate<Workflow> { observer ->
            val poll = WorkflowPoll(PollStopCondition(pollingStopped, id), observer)
            activePolls[id] = poll
            poll.subscribe(lookup)
        }.doFinally { activePolls.remove(id) }
    }

private val activePolls = Collections.synchronizedMap(IdentityHashMap<String, WorkflowPoll>())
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
    @Volatile
    var root: Disposable? = null
        private set

    private val registered = CompletableSubject.create()
    private var rootDisposal = Completable.complete()

    fun subscribe(lookup: Observable<Workflow>) {
        try {
            scoped { lookup.subscribe(this) }
        } finally {
            registered.onComplete()
        }
    }

    // Observe the innermost scheduled disposal before publishing this subscription.
    // The assembled observable and its operators may be shared by other subscribers.
    @Synchronized
    private fun trackDisposal(root: Disposable): Completable? {
        val unsubscribe = root.operatorChain(Disposable::class.java)
            .lastOrNull { it.javaClass.enclosingClass == ObservableUnsubscribeOn::class.java }
        val field = unsubscribe?.singleInstanceField(Disposable::class.java)
        val upstream = field?.get(unsubscribe) as? Disposable ?: return null
        if (upstream is TrackedDisposal) return upstream.disposed
        val tracked = TrackedDisposal(upstream)
        field.set(unsubscribe, tracked)
        return tracked.disposed
    }

    override fun onSubscribe(d: Disposable) {
        onForwarded.get()?.invoke(this)
        rootDisposal = trackDisposal(d) ?: Completable.complete()
        root = d
        downstream.onSubscribe(d)
    }

    override fun onNext(value: Workflow) = downstream.onNext(value)
    override fun onError(e: Throwable) = downstream.onError(e)
    override fun onComplete() = downstream.onComplete()

    fun deadline(root: Disposable, observer: Observer<*>, subscription: Disposable): PollStopCondition? {
        // A blocking observer owns its subscription. Waiting for create to return
        // would prevent the lookup that create is waiting for from starting.
        when (observer.downstreamChain().last()) {
            is BlockingBaseObserver<*>, is BlockingMultiObserver<*> -> return null
        }

        // retry announces an empty holder, then replaces its contents on each attempt.
        // Capture the active attempt before disposal clears the holder.
        val retry = root.operatorChain(Disposable::class.java).last() as? SequentialDisposable
        val attempt = retry?.let { it.get() ?: return null } ?: root
        // subscribeOn announces its holder before the scheduled upstream is attached.
        val disposed = trackDisposal(attempt) ?: rootDisposal
        val emitter = attempt.operatorChain(Disposable::class.java).last() as? ObservableEmitter<*>
        return PollStopCondition(condition.isStopped, condition.workflowId) { scheduler ->
            val checkDisposal = Single.defer {
                synchronized(this) { root.dispose() }
                val canceled = { subscription.isDisposed || observer.disposalRequested() }
                val forwarded = emitter?.forwardedLookup()
                when {
                    canceled() -> Single.just(true)
                    forwarded != null -> Single.just(forwarded === subscription)
                    else -> disposed.observeOn(scheduler).andThen(Single.fromCallable(canceled))
                }
            }.subscribeOn(scheduler)
            // create may await an independent lookup even if it starts after expiry.
            // Forwarded lookups still need to wait for setDisposable.
            if (!registered.hasComplete() && observer.hasIndependentOwner(subscription)) checkDisposal
            else registered.andThen(checkDisposal)
        }
    }

    fun scoped(action: () -> Unit) = currentPoll.scoped(this, action)
}

internal fun Observer<*>.hasIndependentOwner(subscription: Disposable): Boolean {
    val lookup = downstreamChain().last()
    if (lookup !is LambdaObserver<*>) {
        if (lookup is Disposable) return lookup.owns(subscription) || lookup.delegatesToOwner(subscription)
        return lookup is Observer<*> && lookup.hasIndependentResult(subscription)
    }
    val complete = lookup.singleInstanceFieldValue(Action::class.java) ?: return false
    val owner = complete.readableCaptures(Observer::class.java)?.singleOrNull()?.get(complete)
    // A callback may merely log another observer's state. Verify it owns this subscription.
    if (owner != null) return owner.owns(lookup)

    return lookup.owns(subscription) && lookup.allCapturesMatch { name, callback ->
        callback.isIndependentCallback { capture ->
            when (name) {
                "onNext" -> true
                "onError" -> lookup.sharesResultWithOnNext(capture)
                "onComplete" -> lookup.hasSeparateCompletionLog(capture, complete)
                else -> false
            }
        }
    }
}

// Completion may record disposal while the value and error callbacks own a separate result.
private fun LambdaObserver<*>.hasSeparateCompletionLog(log: Any, complete: Any): Boolean {
    if (log !is AtomicBoolean && log !is AtomicReference<*> && log !is CompletableFuture<*>) return false
    val error = readableCaptures(Any::class.java)?.singleOrNull { it.name == "onError" }?.get(this) ?: return false
    return error.readableCaptures(Any::class.java)?.any { field ->
        val result = field.get(error) ?: return@any false
        sharesResultWithOnNext(result) && complete.allCapturesMatch { _, capture -> capture !== result }
    } == true
}

internal fun Any.hasIndependentResult(subscription: Disposable): Boolean {
    val fields = readableCaptures(Any::class.java) ?: return false
    val captures = fields.map { it.get(this) }
    if (captures.filterIsInstance<Observer<*>>().any { !it.owns(subscription) }) return false
    if (captures.none { it is ObservableEmitter<*> }) return true

    // A plain observer can monitor create while completing its own workflow result.
    // A future recording only the emitter state does not establish ownership.
    return fields.any { field ->
        val result = field.get(this) as? CompletableFuture<*> ?: return@any false
        val type = field.genericType as? ParameterizedType ?: return@any false
        !result.isDone && type.actualTypeArguments.singleOrNull() == Workflow::class.java
    }
}

// Logging an error before forwarding it to create still requires registration.
// Only allow emitter monitoring when both callbacks retain the same result holder.
internal fun Any.sharesResultWithOnNext(capture: Any): Boolean {
    if (capture !is CompletableFuture<*> && capture !is AtomicReference<*>) return false
    val next = readableCaptures(Any::class.java)?.singleOrNull { it.name == "onNext" }?.get(this) ?: return false
    return next.readableCaptures(Any::class.java)?.any { it.get(next) === capture } == true
}

internal fun Any.isIndependentCallback(allowMonitoring: (Any) -> Boolean = { false }): Boolean {
    val captures = readableCaptures(Any::class.java)?.mapNotNull { it.get(this) } ?: return false
    return captures.none { it is Observer<*> } &&
        (captures.none { it is ObservableEmitter<*> } || captures.any { it !is ObservableEmitter<*> && allowMonitoring(it) })
}

internal fun Any.allCapturesMatch(predicate: (String, Any) -> Boolean): Boolean {
    val captures = readableCaptures(Any::class.java) ?: return false
    return captures.all { field ->
        val capture = field.get(this)
        capture == null || predicate(field.name, capture)
    }
}

internal fun Any.delegatesToOwner(subscription: Disposable): Boolean {
    // Kotlin can capture the same delegate separately for Observer and Disposable.
    val delegates = readableCaptures(Any::class.java)?.map { it.get(this) } ?: return false
    val owner = delegates.firstOrNull() as? Observer<*> ?: return false
    return delegates.all { it === owner } && owner.owns(subscription)
}

private fun Any.owns(subscription: Disposable): Boolean {
    val upstream = this as? LambdaObserver<*> ?: singleInstanceFieldValue(AtomicReference::class.java) as? AtomicReference<*>
    // Operators such as hide replace the disposable delivered to the owner.
    return upstream?.get()?.operatorChain(Disposable::class.java)?.any { it === subscription } == true
}

private class TrackedDisposal(val upstream: Disposable) : Disposable by upstream {
    val disposed = CompletableSubject.create()

    override fun dispose() {
        try {
            upstream.dispose()
        } finally {
            disposed.onComplete()
        }
    }
}

// While unsubscribeOn holds cleanup, create still owns the disposable returned
// by subscribe. Follow its RxJava operators back to the lookup subscription.
private fun ObservableEmitter<*>.forwardedLookup(): Disposable? {
    val observer = when (val resource = (this as? AtomicReference<*>)?.get()) {
        is LambdaObserver<*> -> resource
        is CompositeDisposable -> resource.resourcesSnapshot().filterIsInstance<LambdaObserver<*>>().singleOrNull()
        is CancellableDisposable -> resource.boundObserver()
        else -> null
    } ?: return null
    // An inner unsubscribeOn must still schedule disposal through the emitter.
    return observer.get()?.operatorChain(Disposable::class.java)
        ?.takeWhile { it.javaClass.enclosingClass != ObservableUnsubscribeOn::class.java }
        ?.lastOrNull() as? SerialDisposable
}

// Signal callbacks can capture the emitter solely for logging. Follow the
// cleanup resource instead, waiting for disposal if its target is ambiguous.
private fun CancellableDisposable.boundObserver(): LambdaObserver<*>? {
    val callback = get() ?: return null
    // An opaque capture (for example a list) may own the poll while the
    // only directly captured observer is being monitored. Wait for disposal.
    val captures = callback.readableCaptures(Disposable::class.java) ?: return null
    return captures.asSequence()
        .mapNotNull { it.get(callback) }
        .flatMap { if (it is CompositeDisposable) it.resourcesSnapshot() else sequenceOf(it) }
        .filterIsInstance<Disposable>()
        // Only Disposable.empty() is inert. An action or another wrapper may dispose the poll.
        .filterNot { it is AtomicReference<*> && it.get() === Functions.EMPTY_RUNNABLE }
        .singleOrNull() as? LambdaObserver<*>
}

internal fun Any.readableCaptures(type: Class<*>) =
    javaClass.declaredFields.filterNot { it.type.isPrimitive || java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .takeIf { fields -> fields.all { type.isAssignableFrom(it.type) && it.trySetAccessible() } }

private fun CompositeDisposable.resourcesSnapshot(): Sequence<*> = synchronized(this) {
    val resources = singleInstanceFieldValue(OpenHashSet::class.java) as? OpenHashSet<*>
    resources?.keys()?.copyOf()?.asSequence() ?: emptySequence<Any>()
}

private fun Any.downstreamChain() = operatorChain(
    Observer::class.java, SingleObserver::class.java, Subscriber::class.java
)

// A downstream unsubscribeOn can be disposed while its upstream still reports active.
private fun Observer<*>.disposalRequested(): Boolean =
    downstreamChain().any { it is Disposable && it.isDisposed }

// Follow only unambiguous RxJava links. Custom observers and callbacks can hold
// references to unrelated subscriptions for monitoring.
private fun Any.operatorChain(vararg types: Class<*>): Sequence<Any> {
    val seen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
    return generateSequence(this) { operator ->
        if (operator is TrackedDisposal) return@generateSequence operator.upstream
        if (operator !is DisposableLambdaObserver<*> &&
            !operator.javaClass.name.startsWith("io.reactivex.rxjava3.internal.operators.")
        ) return@generateSequence null
        if (Disposable::class.java in types && operator.javaClass.enclosingClass == ObservableSubscribeOn::class.java) {
            return@generateSequence operator.subscribeOnUpstream()
        }
        operator.singleInstanceFieldValue(*types)
    }.takeWhile(seen::add)
}

// SubscribeOnObserver itself holds the scheduled task in a separate reference.
internal fun Any.subscribeOnUpstream(): Disposable? {
    val upstream = singleInstanceFieldValue(AtomicReference::class.java) as? AtomicReference<*>
    return upstream?.get() as? Disposable
}

internal fun Any.singleInstanceFieldValue(vararg types: Class<*>): Any? =
    singleInstanceField(*types)?.get(this)

private fun Any.singleInstanceField(vararg types: Class<*>) =
    generateSequence<Class<*>>(javaClass) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }
        .singleOrNull { it.type in types && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        ?.takeIf { it.trySetAccessible() }

internal class PollingV2Client(
    private val delegate: CircleCIAPIClientV2,
    private val asynchronous: Boolean
) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        val lookup = Observable.unsafeCreate<Workflow> { observer ->
            val subscription = SerialDisposable()
            // subscribeOn can start after doFinally removes the poll while unsubscribeOn
            // still holds its cancellation. Only the forwarded observer leads back to that poll.
            val candidate = (currentPoll.get() ?: activePolls[workflowId] ?: observer.downstreamChain().last() as? WorkflowPoll)
                ?.takeIf { it.condition.workflowId == workflowId }
            val root = candidate?.root
            val forwarded = observer.announce(subscription)
            // retry replaces its active subscription instead of announcing again.
            val replacement = (root as? AtomicReference<*>)?.get()
            val direct = candidate != null && (forwarded === candidate || replacement === subscription)
            val condition = when {
                candidate == null -> null
                direct -> candidate.condition
                root != null -> candidate.deadline(root, observer, subscription)
                else -> null
            }
            val request = Observable.defer { delegate.getWorkflowById(workflowId) }
            val upstream = WorkflowSubscription(observer, subscription, if (condition == null) null else candidate)
            when {
                condition == null -> request.subscribe(upstream)
                asynchronous && direct -> withPollStopCondition(condition) { request.subscribe(upstream) }
                asynchronous -> Observable.defer {
                    val source = delegate.getWorkflowById(workflowId)
                    if (source !is AsyncCallSource) source else {
                        Observable.unsafeCreate { target ->
                            withPollStopCondition(condition) { source.subscribe(target) }
                        }
                    }
                }.subscribe(upstream)
                // Coordinators such as zipWith expose the poll downstream without implementing Observer.
                !direct && root !is ObservableEmitter<*> && root !is Observer<*> &&
                    replacement !is Disposable && root!!.downstreamChain().last() !== candidate -> request.subscribe(upstream)
                else -> {
                    Observable.defer {
                        if (!condition.isStopped()) request
                        else condition.cancelOnExpiry?.invoke(synchronousPollScheduler)?.flatMapObservable { canceled ->
                            if (canceled) Observable.never() else request
                        } ?: Observable.never()
                    }.subscribeOn(synchronousPollScheduler).subscribe(upstream)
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
