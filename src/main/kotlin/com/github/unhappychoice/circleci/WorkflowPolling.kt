package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Workflow
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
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
    request = { pollingStopped ->
        Observable.unsafeCreate { observer ->
            withPollStopCondition(pollingStopped) {
                Observable.defer { getWorkflowById(workflowId) }.subscribe(observer)
            }
        }
    }
) { workflow ->
    val status: String? = workflow.status
    check(!status.isNullOrBlank()) { "Workflow $workflowId response must contain a non-blank status" }
    status in terminalWorkflowStatuses
}

internal class SynchronousV2Client(private val delegate: CircleCIAPIClientV2) : CircleCIAPIClientV2 by delegate {
    override fun getWorkflowById(workflowId: String): Observable<Workflow> = Observable.defer {
        val pollingStopped = pollStopCondition.get() ?: return@defer delegate.getWorkflowById(workflowId)
        Observable.defer {
            if (pollingStopped()) Observable.never() else delegate.getWorkflowById(workflowId)
        }.subscribeOn(synchronousPollScheduler)
    }
}

private val terminalWorkflowStatuses = setOf("success", "failed", "canceled", "error", "unauthorized", "not_run")
