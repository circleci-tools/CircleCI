package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.JobTimeseriesResponse
import com.github.unhappychoice.circleci.v2.response.WebhookListResponse
import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object OptionalPaginationSpec : Spek({
    test("a null time series token forwards every filter to the first page") {
        val page = JobTimeseriesResponse(emptyList(), "next")
        val client = object : MockCircleCIAPIClientV2() {
            override fun getJobTimeseries(
                projectSlug: String, workflowName: String, branch: String?, granularity: String?, startDate: String?, endDate: String?
            ): Observable<JobTimeseriesResponse> {
                assertEquals(
                    listOf("gh/org/repo", "ci", "main", "daily", "start", "end"),
                    listOf(projectSlug, workflowName, branch, granularity, startDate, endDate)
                )
                return Observable.just(page)
            }
        }

        client.getJobTimeseries("gh/org/repo", "ci", "main", "daily", "start", "end", pageToken = null)
            .test().assertResult(page)
    }

    test("a null webhook token preserves the scope and disabled filter") {
        val page = WebhookListResponse(emptyList(), "next")
        val client = object : MockCircleCIAPIClientV2() {
            override fun getWebhooks(scopeId: String, scopeType: String, isEnabled: Boolean?): Observable<WebhookListResponse> {
                assertEquals("project-id", scopeId)
                assertEquals("project", scopeType)
                assertEquals(false, isEnabled)
                return Observable.just(page)
            }
        }

        client.getWebhooks("project-id", "project", false, pageToken = null)
            .test().assertResult(page)
    }

    test("first-page clients reject continuation tokens without returning items") {
        val client = MockCircleCIAPIClientV2()
        client.getJobTimeseries("gh/org/repo", "ci", pageToken = "next").test()
            .assertFailure(UnsupportedOperationException::class.java)
        client.getWebhooks("project-id", "project", false, "next").test()
            .assertFailure(UnsupportedOperationException::class.java)
        client.getWorkflowJobs("workflow", "next").test()
            .assertFailure(UnsupportedOperationException::class.java)
    }

    test("workflowJobs emits the first job only once before reporting unsupported pagination") {
        val client = MockCircleCIAPIClientV2()
        val job = client.getWorkflowJobs("workflow").blockingSingle().items.single()

        client.workflowJobs("workflow").test().awaitDone(5, SECONDS)
            .assertFailure(UnsupportedOperationException::class.java, job)
    }
})
