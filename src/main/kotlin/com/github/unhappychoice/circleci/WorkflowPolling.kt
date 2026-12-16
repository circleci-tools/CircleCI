package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.functions.Function
import io.reactivex.rxjava3.functions.Predicate
import io.reactivex.rxjava3.internal.disposables.SequentialDisposable
import io.reactivex.rxjava3.internal.observers.LambdaObserver
import io.reactivex.rxjava3.internal.operators.observable.ObservableFilter
import io.reactivex.rxjava3.internal.operators.observable.ObservableHide
import io.reactivex.rxjava3.internal.operators.observable.ObservableMap
import io.reactivex.rxjava3.internal.operators.observable.ObservableUnsubscribeOn
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.CompletableSubject
import okhttp3.Request
import org.reactivestreams.Subscriber
import retrofit2.Invocation
import java.util.Collections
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
    private val disposed = CompletableSubject.create()

    fun subscribe(lookup: Observable<Workflow>) {
        try {
            scoped { trackDisposal(lookup).subscribe(this) }
        } finally {
            registered.onComplete()
        }
    }

    // An opaque decorator may reveal which lookup it owns only when disposal
    // reaches it. Signal that point on the original unsubscribeOn scheduler.
    private fun <T : Any> trackDisposal(lookup: Observable<T>): Observable<T> {
        if (lookup is ObservableHide<T>) {
            return trackDisposal(Observable.wrap(lookup.source())).hide()
        }
        if (lookup is ObservableFilter<T>) {
            @Suppress("UNCHECKED_CAST")
            val predicate = lookup.singleInstanceFieldValue(Predicate::class.java) as? Predicate<in T>
            if (predicate != null) return trackDisposal(Observable.wrap(lookup.source())).filter(predicate)
        }
        if (lookup is ObservableMap<*, T>) {
            // Reapply the original mapper to its own source, which may emit a different type.
            @Suppress("UNCHECKED_CAST")
            val mapper = lookup.singleInstanceFieldValue(Function::class.java) as? Function<Any, T>
            if (mapper != null) return trackDisposal(Observable.wrap(lookup.source())).map(mapper)
        }
        if (lookup is ObservableUnsubscribeOn<T>) {
            val scheduler = lookup.singleInstanceFieldValue(Scheduler::class.java) as? Scheduler
            if (scheduler != null) {
                return Observable.wrap(lookup.source()).doFinally(disposed::onComplete).unsubscribeOn(scheduler)
            }
        }
        disposed.onComplete()
        return lookup
    }

    override fun onSubscribe(d: Disposable) {
        onForwarded.get()?.invoke(this)
        root = d
        downstream.onSubscribe(d)
    }

    override fun onNext(value: Workflow) = downstream.onNext(value)
    override fun onError(e: Throwable) = downstream.onError(e)
    override fun onComplete() = downstream.onComplete()

    fun deadline(root: Disposable, observer: Observer<*>, subscription: Disposable) =
        PollStopCondition(condition.isStopped, condition.workflowId) { scheduler ->
            val checkDisposal = Single.defer {
                synchronized(this) { root.dispose() }
                val canceled = { subscription.isDisposed || observer.disposalRequested() }
                val forwarded = root.forwardedLookup()
                when {
                    canceled() -> Single.just(true)
                    forwarded != null -> Single.just(forwarded === subscription)
                    else -> disposed.observeOn(scheduler).andThen(Single.fromCallable(canceled))
                }
            }.subscribeOn(scheduler)
            // Reentrant admission can run between subscribe and setDisposable.
            // A queue worker must be able to finish a lookup that create is awaiting.
            if (currentPoll.get() === this) registered.andThen(checkDisposal) else checkDisposal
        }

    fun scoped(action: () -> Unit) = currentPoll.scoped(this, action)
}

// While unsubscribeOn holds cleanup, create still owns the disposable returned
// by subscribe. Only a direct lambda subscription identifies the lookup here.
private fun Disposable.forwardedLookup(): SerialDisposable? {
    val emitter = operatorChain(Disposable::class.java).last() as? ObservableEmitter<*> ?: return null
    val observer = (emitter as? AtomicReference<*>)?.get() as? LambdaObserver<*> ?: return null
    return observer.get() as? SerialDisposable
}

// retry announces an empty holder before subscribing to the decorator. A
// forwarded onSubscribe fills it synchronously, even under unsubscribeOn.
private fun Disposable.awaitingRetrySubscription(): Boolean {
    val retry = operatorChain(Disposable::class.java).last() as? SequentialDisposable ?: return false
    return retry.get() == null
}

private fun Observer<*>.downstreamChain() = operatorChain(Observer::class.java, Subscriber::class.java)

// A downstream unsubscribeOn can be disposed while its upstream still reports active.
private fun Observer<*>.disposalRequested(): Boolean =
    downstreamChain().any { it is Disposable && it.isDisposed }

// Follow only unambiguous RxJava links. Custom observers and callbacks can hold
// references to unrelated subscriptions for monitoring.
private fun Any.operatorChain(vararg types: Class<*>): Sequence<Any> {
    val seen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
    return generateSequence(this) { operator ->
        if (!operator.javaClass.name.startsWith("io.reactivex.rxjava3.internal.operators.")) return@generateSequence null
        operator.singleInstanceFieldValue(*types)
    }.takeWhile(seen::add)
}

internal fun Any.singleInstanceFieldValue(vararg types: Class<*>): Any? =
    generateSequence<Class<*>>(javaClass) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }
        .singleOrNull { it.type in types && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        ?.takeIf { it.trySetAccessible() }
        ?.let { it.get(this) }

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
                root?.awaitingRetrySubscription() == true -> null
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
                !direct && root !is ObservableEmitter<*> && root !is Observer<*> &&
                    replacement !is Disposable -> request.subscribe(upstream)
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
