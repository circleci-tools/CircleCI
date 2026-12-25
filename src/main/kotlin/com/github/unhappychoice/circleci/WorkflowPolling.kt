package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Request
import retrofit2.Invocation
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration

/**
 * Polls [CircleCIAPIClientV2.getWorkflowById] on subscription and returns the first terminal snapshot.
 * The first poll is scheduled immediately and subsequent polls wait [pollInterval] after completion.
 * Run and workflow lookup subscriptions share eight workers and 256 pending slots across clients.
 * Synchronous HTTP requests use a separate pool with the same limits.
 * All waits share 528 disposal slots until termination or completion of cancellation.
 * A full queue or exhausted disposal slots emit a [java.util.concurrent.RejectedExecutionException].
 * Under saturation, the subscribing thread may run poll admission and deliver the rejection inline.
 * If all 528 shared poll notification slots are reserved, a new wait emits the same error
 * on the subscribing thread before the first poll.
 * Both durations must be positive and finite. [timeout] includes queueing and requests.
 * Unknown nonblank statuses continue polling until a known terminal status or the deadline.
 * Each response must have a non-blank ID matching the requested ID or the wait emits an [IllegalStateException].
 * A response with a missing, null, or blank status emits an [IllegalStateException].
 * A timeout emits a [TimeoutException]. Request errors are forwarded and disposing stops polling.
 */
fun CircleCIAPIClientV2.waitForWorkflow(workflowId: String, pollInterval: Duration, timeout: Duration): Single<Workflow> =
    waitForWorkflow(
        workflowId, pollInterval, timeout,
        requestScheduler = null, timerScheduler = pollTimerScheduler,
        disposalPool = pollDisposals, nanoTime = System::nanoTime
    )

internal fun CircleCIAPIClientV2.waitForWorkflow(
    workflowId: String,
    pollInterval: Duration,
    timeout: Duration,
    requestScheduler: Scheduler?,
    timerScheduler: Scheduler,
    timeoutScheduler: Scheduler = requestScheduler ?: Schedulers.io(),
    notifyScheduler: Scheduler? = requestScheduler,
    disposalPool: DisposalPool? = null,
    nanoTime: () -> Long = { timerScheduler.now(NANOSECONDS) }
): Single<Workflow> = pollUntilTerminal(
    pollInterval, timeout, requestScheduler, timerScheduler, timeoutScheduler, notifyScheduler, disposalPool, nanoTime,
    timeoutError = { TimeoutException("Workflow $workflowId did not finish within $timeout") },
    request = { pollingStopped -> workflowLookup(workflowId, pollingStopped) }
) { workflow ->
    checkPollingId("Workflow", workflowId, workflow.id)
    val status: String? = workflow.status
    check(!status.isNullOrBlank()) { "Workflow $workflowId response must contain a non-blank status" }
    status in terminalWorkflowStatuses
}

private fun CircleCIAPIClientV2.workflowLookup(workflowId: String, pollingStopped: () -> Boolean): Observable<Workflow> =
    Observable.defer {
        // A distinct ID instance identifies this poll across scheduler switches, even for equal IDs.
        val pollId = String(workflowId.toCharArray())
        val lookup = getWorkflowById(pollId)
        val stopCondition = PollStopCondition(pollingStopped, pollId)
        workflowPolls[pollId] = pollingStopped
        Observable.unsafeCreate<Workflow> { observer ->
            withPollStopCondition(stopCondition) {
                lookup.subscribe(observer)
            }
        }.doFinally { workflowPolls.remove(pollId) }
    }

internal class SynchronousV2Client(private val delegate: CircleCIAPIClientV2) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> = Observable.defer {
        val pollingStopped = pollStopCondition.get()?.takeIf { it.workflowId == workflowId }?.isStopped
            ?: workflowPolls[workflowId]
            ?: return@defer delegate.getWorkflowById(workflowId)
        synchronousPoll(pollingStopped) { delegate.getWorkflowById(workflowId) }
    }
}

internal fun PollStopCondition.matches(request: Request): Boolean {
    if (workflowId == null) return true
    val invocation = request.tag(Invocation::class.java) ?: return false
    return invocation.method().isAnnotationPresent(WorkflowLookup::class.java) &&
        invocation.arguments().singleOrNull() == workflowId
}

private val workflowPolls = Collections.synchronizedMap(IdentityHashMap<String, () -> Boolean>())

private val terminalWorkflowStatuses = setOf("success", "failed", "canceled", "error", "unauthorized", "not_run")
