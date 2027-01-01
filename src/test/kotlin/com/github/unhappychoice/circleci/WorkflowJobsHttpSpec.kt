package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Job
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.http.GET
import java.util.concurrent.TimeUnit.SECONDS

object WorkflowJobsHttpSpec : Spek({
    test("declares the workflow jobs route on the token-aware overload") {
        val service = CircleCIAPIClientV2Service::class.java
        val firstPage = service.getMethod("getWorkflowJobs", String::class.java)
        val paginated = service.getMethod("getWorkflowJobs", String::class.java, String::class.java)

        assertTrue(firstPage.isDefault)
        assertNull(firstPage.getAnnotation(GET::class.java))
        assertEquals("workflow/{id}/job", paginated.getAnnotation(GET::class.java)?.value)
    }

    test("getWorkflowJobs preserves dependency conditions and optional actor IDs") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse(
                    headers = headersOf("Content-Type", "application/json"),
                    body = """
                    {
                      "items": [
                        {
                          "id": "approve", "name": "approve", "type": "approval", "status": "success",
                          "started_at": "2026-01-01T00:00:00Z",
                          "approval_request_id": "d212e286-9962-4ed7-92e2-8699622ed720",
                          "approved_by": "74be7583-44de-42a6-be75-8344de52a6f2",
                          "dependencies": ["build"],
                          "requires": {"build": ["success"]}
                        },
                        {
                          "id": "cleanup", "name": "cleanup", "type": "build", "status": "canceled",
                          "started_at": "2026-01-01T00:00:00Z",
                          "job_number": 2147483648,
                          "project_slug": "gh/example/project", "approval_request_id": null,
                          "canceled_by": "a3349b77-90f7-4a39-b49b-7790f7da3943",
                          "dependencies": ["build"],
                          "requires": {"build": ["failed", "canceled"]}
                        },
                        {
                          "id": "legacy", "name": "legacy", "type": "build", "status": "blocked",
                          "started_at": "2026-01-01T00:00:00Z",
                          "dependencies": ["build"], "requires": null
                        }
                      ],
                      "next_page_token": null
                    }
                    """.trimIndent()
                )
            )
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val jobs = client.getWorkflowJobs("workflow-id").blockingSingle().items

            assertEquals(3, jobs.size)
            assertEquals(2147483648L, jobs[1].jobNumber)
            assertNull(jobs[0].jobNumber)
            assertNull(jobs[0].projectSlug)
            assertEquals("gh/example/project", jobs[1].projectSlug)
            assertNull(jobs[1].approvalRequestId)
            assertEquals(List(3) { listOf("build") }, jobs.map { it.dependencies })
            assertEquals(mapOf("build" to listOf("success")), jobs[0].requires)
            assertEquals(mapOf("build" to listOf("failed", "canceled")), jobs[1].requires)
            assertNull(jobs[2].requires)
            assertEquals("d212e286-9962-4ed7-92e2-8699622ed720", jobs[0].approvalRequestId)
            assertEquals("74be7583-44de-42a6-be75-8344de52a6f2", jobs[0].approvedBy)
            assertEquals("a3349b77-90f7-4a39-b49b-7790f7da3943", jobs[1].canceledBy)
            assertNull(jobs[2].approvedBy)
            assertNull(jobs[2].canceledBy)
            assertEquals("/api/v2/workflow/workflow-id/job", server.takeRequest().target)
        }
    }

    test("preserves workflow job fields when serializing a decoded job") {
        val gson = Gson()
        val json = JsonParser.parseString(workflowJobJson("build"))
        val job = gson.fromJson(json, Job::class.java)

        assertEquals(json, gson.toJsonTree(job))
    }

    listOf("id", "name", "type", "status", "started_at", "dependencies").forEach { field ->
        test("rejects missing and null workflow job field $field before emitting the page or its jobs") {
            val job = JsonParser.parseString(workflowJobJson("test")).asJsonObject
            job.remove(field)
            assertInvalidJob(job.toString(), field)
            job.add(field, JsonNull.INSTANCE)
            assertInvalidJob(job.toString(), field)
        }
    }

    test("rejects a null dependency and identifies its index") {
        val job = JsonParser.parseString(workflowJobJson("test")).asJsonObject
        job.getAsJsonArray("dependencies").apply {
            add("build")
            add(JsonNull.INSTANCE)
        }
        assertInvalidJob(job.toString(), "dependencies[1]")
    }

    listOf(
        """{"build":null}""" to "requires[build]",
        """{"build":["success"],"test":["failed",null]}""" to "requires[test][1]"
    ).forEach { (requires, field) ->
        test("rejects null at $field before emitting the page or its jobs") {
            val job = JsonParser.parseString(workflowJobJson("deploy")).asJsonObject
            job.add("requires", JsonParser.parseString(requires))
            assertInvalidJob(job.toString(), field)
        }
    }

    test("rejects a null workflow job") {
        assertInvalidJob("null", "job")
    }

    test("fetches the next workflow job page using the returned token") {
        MockWebServer().use { server ->
            server.start()
            val path = "/api/v2/workflow/workflow-id/job"
            server.enqueue(MockResponse(body = """{"items":[${workflowJobJson("build")}],"next_page_token":"page + token"}"""))
            server.enqueue(MockResponse(body = """{"items":[${workflowJobJson("test")}],"next_page_token":null}"""))
            server.enqueue(MockResponse(body = """{"items":[],"next_page_token":null}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val firstPage = client.getWorkflowJobs("workflow-id").blockingSingle()
            assertEquals(path, server.takeRequest(1, SECONDS)?.target)
            assertEquals("build", firstPage.items.single().id)
            assertEquals(emptyList<String>(), firstPage.items.single().dependencies)
            assertEquals("page + token", firstPage.nextPageToken)

            val secondPage = client.getWorkflowJobs("workflow-id", firstPage.nextPageToken).blockingSingle()
            assertEquals("$path?page-token=page%20%2B%20token", server.takeRequest(1, SECONDS)?.target)
            assertEquals("test", secondPage.items.single().id)
            assertNull(secondPage.items.single().requires)
            assertNull(secondPage.nextPageToken)

            assertTrue(client.getWorkflowJobs("workflow-id", null).blockingSingle().items.isEmpty())
            assertEquals(path, server.takeRequest(1, SECONDS)?.target)
        }
    }
})

internal fun workflowJobJson(name: String) = """
    {
      "id": "$name", "name": "$name", "type": "build", "status": "success",
      "started_at": "2026-01-01T00:00:00Z", "dependencies": []
    }
""".trimIndent()

private fun assertInvalidJob(job: String, field: String) {
    MockWebServer().use { server ->
        server.start()
        val body = """{"items":[${workflowJobJson("build")},$job],"next_page_token":null}"""
        repeat(2) { server.enqueue(MockResponse(body = body)) }
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

        client.getWorkflowJobs("workflow-id").test().awaitDone(5, SECONDS)
            .assertFailure(JsonParseException::class.java).assertError { it.message!!.contains(field) }
        client.workflowJobs("workflow-id").test().awaitDone(5, SECONDS)
            .assertFailure(JsonParseException::class.java).assertError { it.message!!.contains(field) }
    }
}
