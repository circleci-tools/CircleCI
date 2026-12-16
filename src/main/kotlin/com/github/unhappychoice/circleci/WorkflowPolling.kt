package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.functions.Action
import io.reactivex.rxjava3.functions.Consumer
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
            val poll = WorkflowPoll(PollStopCondition(pollingStopped, workflowId), observer)
            poll.subscribe(lookup)
        }
    }

private val currentPoll = ThreadLocal<WorkflowPoll>()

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
        root = d
        downstream.onSubscribe(d)
    }

    override fun onNext(value: Workflow) = downstream.onNext(value)
    override fun onError(e: Throwable) = downstream.onError(e)
    override fun onComplete() = downstream.onComplete()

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

// subscribeOn can move subscription to a worker without the thread-local scope.
// The downstream observer identifies a candidate. Its disposable must still own the lookup.
private fun Observer<*>.downstreamPoll(): WorkflowPoll? {
    val visited = IdentityHashMap<Observer<*>, Boolean>()
    return generateSequence(this) { observer ->
        observer.readField("downstream") as? Observer<*> ?: observer.emitterObserver()
    }
        .takeWhile { visited.put(it, true) == null }
        .filterIsInstance<WorkflowPoll>()
        .firstOrNull()
}

// A lambda subscription has no downstream field. A captured create emitter
// provides the next observer, but only its disposable establishes ownership.
private fun Observer<*>.emitterObserver(): Observer<*>? {
    val callback = readField("onNext") as? Consumer<*> ?: return null
    return callback.javaClass.declaredFields.asSequence()
        .filterNot { Modifier.isStatic(it.modifiers) }
        .mapNotNull { it.readIfAccessible(callback) }
        .filterIsInstance<ObservableEmitter<*>>()
        .firstNotNullOfOrNull { it.readField("observer") as? Observer<*> }
}

// Follow the poll's cancellation chain. An observer or callback can reference the
// poll for logging without ever handing its subscription to the poll.
private fun Any.upstreams(): Sequence<Any> = sequence {
    val visited = IdentityHashMap<Any, Boolean>()
    val pending = ArrayDeque<Any>()
    pending.add(this@upstreams)
    while (pending.isNotEmpty()) {
        val current = pending.removeLast()
        if (visited.put(current, true) != null) continue
        yield(current)
        when (current) {
            is CompositeDisposable -> pending.addAll(current.children())
            is SerialDisposable -> current.get()?.let(pending::add)
            is Array<*> -> current.filterNotNullTo(pending)
            else -> {
                if (current is AtomicReference<*>) current.get()?.let(pending::add)
                current.upstreamFields().forEach(pending::add)
            }
        }
    }
}

private fun Sequence<Any>.owns(subscription: Disposable): Boolean = any { it === subscription }

// RxJava exposes no iterator. Snapshot the OpenHashSet under the composite's
// lock so clear/dispose cannot race the copy, then traverse each child unlocked.
private fun CompositeDisposable.children(): List<Disposable> = synchronized(this) {
    val keys = readField("resources")?.readField("keys") as? Array<*>
    keys.orEmpty().filterIsInstance<Disposable>()
}

internal fun Any.readField(name: String): Any? =
    generateSequence<Class<*>>(javaClass) { it.superclass }
        .mapNotNull { type -> type.declaredFields.firstOrNull { it.name == name } }
        .firstOrNull()?.readIfAccessible(this)

// RxJava stores upstreams in inherited fields, atomic references and (for zip
// and flatMap) arrays of inner observers. Custom disposables may delegate disposal.
private fun Any.upstreamFields(): Sequence<Any> =
    generateSequence<Class<*>>(javaClass) { it.superclass }
        .takeWhile { it != Any::class.java }
        .flatMap { it.declaredFields.asSequence() }
        .filterNot { Modifier.isStatic(it.modifiers) }
        .filter {
            it.name == "upstream" || it.name == "observers" ||
                ((this is Action || (this is Runnable || this is Disposable) && this !is Observer<*>) &&
                    Disposable::class.java.isAssignableFrom(it.type))
        }
        .mapNotNull { it.readIfAccessible(this) }

private fun PollStopCondition.emitterDeadline(chain: Sequence<Any>, subscription: Disposable): PollStopCondition? {
    if (chain.none { it is ObservableEmitter<*> }) return null
    // create can attach the disposable only after subscribe returns. Recheck
    // ownership when a worker or the async queue admits the request.
    return PollStopCondition({ isStopped() && chain.owns(subscription) }, workflowId)
}

private fun Field.readIfAccessible(receiver: Any): Any? =
    if (trySetAccessible()) get(receiver) else null

internal class PollingV2Client(
    private val delegate: CircleCIAPIClientV2,
    private val asynchronous: Boolean
) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        val lookup = Observable.unsafeCreate<Workflow> { observer ->
            val subscription = SerialDisposable()
            val candidate = (currentPoll.get() ?: observer.downstreamPoll())
                ?.takeIf { it.condition.workflowId == workflowId }
            observer.onSubscribe(subscription)
            val chain = candidate?.root?.upstreams()
            val poll = candidate?.takeIf { chain?.owns(subscription) == true }
            val condition = poll?.condition ?: chain?.let { candidate.condition.emitterDeadline(it, subscription) }
            val request = Observable.defer { delegate.getWorkflowById(workflowId) }
            val upstream = WorkflowSubscription(observer, subscription, poll)
            when {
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
