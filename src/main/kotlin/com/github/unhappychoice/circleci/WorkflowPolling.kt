package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Request
import retrofit2.Invocation
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeoutException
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
    getWorkflowById(workflowId).lift { observer ->
        WorkflowPollObserver(observer, PollStopCondition(pollingStopped, workflowId))
    }

internal class PollingV2Client(
    private val delegate: CircleCIAPIClientV2,
    private val asynchronous: Boolean
) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> {
        val request = Observable.defer { delegate.getWorkflowById(workflowId) }
        val lookup = Observable.unsafeCreate<Workflow> { observer ->
            val condition = observer.workflowPoll()?.takeIf { it.workflowId == workflowId }
            when {
                condition == null -> request.subscribe(observer)
                asynchronous -> withPollStopCondition(condition) { request.subscribe(observer) }
                else -> Observable.defer {
                    if (condition.isStopped()) Observable.never() else request
                }.subscribeOn(synchronousPollScheduler).subscribe(observer)
            }
        }
        return if (asynchronous) AsyncObservable(lookup) else lookup
    }
}

private class WorkflowPollObserver<T : Any>(
    downstream: Observer<T>,
    val condition: PollStopCondition
) : Observer<T> by downstream

// Operators such as retry send onSubscribe before subscribing to the lookup.
// Follow only RxJava's downstream observers, never a separate subscriber to the same source.
private fun Observer<*>.workflowPoll(): PollStopCondition? =
    generateSequence(this) { it.downstreamObserver() }
        .filterIsInstance<WorkflowPollObserver<*>>()
        .firstOrNull()?.condition

private fun Observer<*>.downstreamObserver(): Observer<*>? {
    if (!javaClass.name.startsWith("io.reactivex.rxjava3.internal.operators.")) return null
    val field = generateSequence<Class<*>>(javaClass) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }
        .filter { it.name == "downstream" && it.type == Observer::class.java }
        .firstOrNull { it.trySetAccessible() } ?: return null
    return field.get(this) as Observer<*>
}

internal fun PollStopCondition.matches(request: Request): Boolean {
    if (workflowId == null) return true
    val invocation = request.tag(Invocation::class.java) ?: return false
    return invocation.method() == workflowLookupMethod && invocation.arguments().singleOrNull() == workflowId
}

private val terminalWorkflowStatuses = setOf("success", "failed", "canceled", "error", "unauthorized", "not_run")

private val workflowLookupMethod = CircleCIAPIClientV2::class.java.getMethod("getWorkflowById", String::class.java)
