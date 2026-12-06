package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import com.github.unhappychoice.circleci.v2.response.Job
import com.github.unhappychoice.circleci.v2.response.TestsResponse
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.rx3.rxFlowable

/** Streams a workflow's jobs in API order, starting from the first page on each subscription. */
fun CircleCIAPIClientV2.workflowJobs(workflowId: String): Flowable<Job> =
    paginate({ getWorkflowJobs(workflowId, it) }) { it.items to it.nextPageToken }

/** Streams a job's test results in API order, starting from the first page on each subscription. */
fun CircleCIAPIClientV2.jobTests(projectSlug: String, jobNumber: String): Flowable<TestsResponse.Test> =
    paginate({ getTests(projectSlug, jobNumber, it) }) { it.items to it.nextPageToken }

/** Streams a job's artifacts in API order, starting from the first page on each subscription. */
fun CircleCIAPIClientV2.jobArtifacts(projectSlug: String, jobNumber: String): Flowable<Artifact> =
    paginate({ getJobArtifacts(projectSlug, jobNumber, it) }) { it.items to it.nextPageToken }

private fun <Page : Any, Item : Any> paginate(
    fetch: (String?) -> Observable<Page>,
    unpack: (Page) -> Pair<List<Item>, String?>
): Flowable<Item> = rxFlowable {
    val usedTokens = mutableSetOf<String>()
    var pageToken: String? = null
    do {
        ensureActive()
        check(pageToken == null || usedTokens.add(pageToken)) {
            "Repeated continuation token during job result pagination"
        }
        val (items, nextPageToken) = unpack(fetch(pageToken).await())
        items.forEach { send(it) }
        pageToken = nextPageToken
    } while (pageToken != null)
}
