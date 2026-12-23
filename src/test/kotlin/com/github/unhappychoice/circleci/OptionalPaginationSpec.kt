package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.JobTimeseriesResponse
import com.github.unhappychoice.circleci.v2.response.WebhookListResponse
import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object OptionalPaginationSpec : Spek({
    test("a null page token preserves all job time series filters") {
        val first = JobTimeseriesResponse(emptyList(), "next")
        val client = object : MockCircleCIAPIClientV2() {
            override fun getJobTimeseries(
                projectSlug: String, workflowName: String, branch: String?, granularity: String?,
                startDate: String?, endDate: String?
            ): Observable<JobTimeseriesResponse> {
                assertEquals("gh/org/project", projectSlug)
                assertEquals("ci", workflowName)
                assertEquals("main", branch)
                assertEquals("daily", granularity)
                assertEquals("2025-01-01", startDate)
                assertEquals("2025-01-03", endDate)
                return Observable.just(first)
            }
        }

        client.getJobTimeseries("gh/org/project", "ci", "main", "daily", "2025-01-01", "2025-01-03", null)
            .test().assertResult(first)
    }

    test("a null page token preserves the webhook scope and enabled filter") {
        val first = WebhookListResponse(emptyList(), "next")
        val client = object : MockCircleCIAPIClientV2() {
            override fun getWebhooks(scopeId: String, scopeType: String, isEnabled: Boolean?): Observable<WebhookListResponse> {
                assertEquals("project-id", scopeId)
                assertEquals("project", scopeType)
                assertEquals(false, isEnabled)
                return Observable.just(first)
            }
        }

        client.getWebhooks("project-id", "project", false, null)
            .test().assertResult(first)
    }

    test("a first-page-only client rejects continuation tokens without emitting a page") {
        val client = MockCircleCIAPIClientV2()
        client.getJobTimeseries("gh/org/project", "ci", pageToken = "next").test()
            .assertFailure(UnsupportedOperationException::class.java)
        client.getWebhooks("project-id", "project", false, "next").test()
            .assertFailure(UnsupportedOperationException::class.java)
        client.getWorkflowJobs("workflow", "next").test()
            .assertFailure(UnsupportedOperationException::class.java)
    }

    test("workflowJobs emits the first page only once before reporting unsupported pagination") {
        val client = MockCircleCIAPIClientV2()
        val first = client.getWorkflowJobs("workflow").blockingSingle()
        client.getWorkflowJobs("workflow", null).test().assertResult(first)
        client.workflowJobs("workflow").test().awaitDone(5, SECONDS)
            .assertFailure(UnsupportedOperationException::class.java, first.items.single())
    }
})
