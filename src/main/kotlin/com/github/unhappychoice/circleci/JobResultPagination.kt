package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import com.github.unhappychoice.circleci.v2.response.Job
import com.github.unhappychoice.circleci.v2.response.TestsResponse
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.rx3.rxFlowable
import java.util.concurrent.atomic.AtomicLong

private const val DEFAULT_MAX_PAGES = 1_000

/** Streams a workflow's jobs in API order, starting from the first page on each subscription. */
fun CircleCIAPIClientV2.workflowJobs(workflowId: String): Flowable<Job> =
    workflowJobs(workflowId, DEFAULT_MAX_PAGES)

/** Streams a workflow's jobs with a positive [maxPages] limit per subscription. */
fun CircleCIAPIClientV2.workflowJobs(workflowId: String, maxPages: Int): Flowable<Job> =
    paginate(maxPages, { getWorkflowJobs(workflowId, it) }) { it.items to it.nextPageToken }

/** Streams a job's test results in API order, starting from the first page on each subscription. */
fun CircleCIAPIClientV2.jobTests(projectSlug: String, jobNumber: String): Flowable<TestsResponse.Test> =
    jobTests(projectSlug, jobNumber, DEFAULT_MAX_PAGES)

/** Streams a job's test results with a positive [maxPages] limit per subscription. */
fun CircleCIAPIClientV2.jobTests(projectSlug: String, jobNumber: String, maxPages: Int): Flowable<TestsResponse.Test> =
    paginate(maxPages, { getTests(projectSlug, jobNumber, it) }) { it.items to it.nextPageToken }

/** Streams a job's artifacts in API order, starting from the first page on each subscription. */
fun CircleCIAPIClientV2.jobArtifacts(projectSlug: String, jobNumber: String): Flowable<Artifact> =
    jobArtifacts(projectSlug, jobNumber, DEFAULT_MAX_PAGES)

/** Streams a job's artifacts with a positive [maxPages] limit per subscription. */
fun CircleCIAPIClientV2.jobArtifacts(projectSlug: String, jobNumber: String, maxPages: Int): Flowable<Artifact> =
    paginate(maxPages, { getJobArtifacts(projectSlug, jobNumber, it) }) { it.items to it.nextPageToken }

private fun <Page : Any, Item : Any> paginate(
    maxPages: Int,
    fetch: (String?) -> Observable<Page>,
    unpack: (Page) -> Pair<List<Item>, String?>
): Flowable<Item> = Flowable.defer {
    require(maxPages > 0) { "maxPages must be positive" }
    val demand = AtomicLong()
    val demandChanged = Channel<Unit>(Channel.CONFLATED)
    rxFlowable<Item> {
        val usedTokens = mutableSetOf<String>()
        var pagesFetched = 0
        var pageToken: String? = null
        while (true) {
            while (demand.get() == 0L) demandChanged.receive()
            ensureActive()
            val (items, nextPageToken) = unpack(fetch(pageToken).await())
            pagesFetched++
            items.forEach { item ->
                send(item)
                demand.updateAndGet { if (it == Long.MAX_VALUE) it else it - 1 }
            }
            if (nextPageToken == null) break
            ensureActive()
            check(usedTokens.add(nextPageToken)) {
                "Repeated continuation token during job result pagination"
            }
            check(pagesFetched < maxPages) {
                "Job result pagination exceeded the page budget of $maxPages"
            }
            pageToken = nextPageToken
        }
    }.doOnRequest { count ->
        if (count > 0) {
            demand.getAndUpdate { it.coerceAtMost(Long.MAX_VALUE - count) + count }
            demandChanged.trySend(Unit)
        }
    }
}
