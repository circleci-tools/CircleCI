package com.github.unhappychoice.circleci

import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

object WorkflowHttpSpec : Spek({
    listOf(204, 205).forEach { code ->
        test("async waitForWorkflow fails after one request on HTTP $code") {
            MockWebServer().use { server ->
                server.enqueue(MockResponse(code = code))
                server.enqueue(MockResponse(body = workflowJson("workflow-id")))
                server.start()
                val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV2()

                client.waitForWorkflow("workflow-id", 10.milliseconds, 5.seconds).test().awaitDone(10, SECONDS)
                    .assertFailure(IllegalStateException::class.java)
                assertEquals(1, server.requestCount)
            }
        }
    }

    test("async waitForWorkflow polls until a running workflow reaches success") {
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = workflowJson("workflow-id", statusJson = "\"running\"")))
            server.enqueue(MockResponse(body = workflowJson("workflow-id")))
            server.start()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV2()

            client.waitForWorkflow("workflow-id", 10.milliseconds, 5.seconds).test().awaitDone(10, SECONDS)
                .assertComplete().assertNoErrors().assertValue { it.status == "success" }
            assertEquals(2, server.requestCount)
        }
    }

    mapOf("omitted" to null, "null" to "null", "empty" to "\"\"", "whitespace-only" to "\" \\t\"")
        .forEach { (name, statusJson) ->
            test("waitForWorkflow rejects a $name status after one request") {
                MockWebServer().use { server ->
                    server.start()
                    val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                    server.enqueue(MockResponse(body = workflowJson("workflow-id", statusJson = statusJson)))
                    server.enqueue(MockResponse(body = workflowJson("workflow-id")))

                    val result = client.waitForWorkflow("workflow-id", 1.seconds, 5.seconds)
                        .test()
                        .awaitDone(10, SECONDS)

                    result.assertNoValues().assertNotComplete().assertError { error ->
                        error is IllegalStateException &&
                            error.message == "Workflow workflow-id response must contain a non-blank status"
                    }
                    assertEquals(1, server.requestCount)
                }
            }
        }

    listOf("false", "42").forEach { statusJson ->
        test("waitForWorkflow rejects status $statusJson after one request") {
            MockWebServer().use { server ->
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                server.enqueue(MockResponse(body = workflowJson("workflow-id", statusJson = statusJson)))
                server.enqueue(MockResponse(body = workflowJson("workflow-id")))

                client.waitForWorkflow("workflow-id", 1.milliseconds, 5.seconds)
                    .test().awaitDone(5, SECONDS).assertFailure(JsonSyntaxException::class.java)
                assertEquals(1, server.requestCount)
            }
        }
    }

    test("waitForWorkflow keeps polling after an unfamiliar string status") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = workflowJson("workflow-id", statusJson = "\"42\"")))
            server.enqueue(MockResponse(body = workflowJson("workflow-id")))

            client.waitForWorkflow("workflow-id", 1.milliseconds, 5.seconds)
                .test().awaitDone(5, SECONDS).assertComplete().assertValue { it.status == "success" }
            assertEquals(2, server.requestCount)
        }
    }

    test("an expired poll leaves a different synchronous workflow lookup eligible") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = workflowJson("independent")))

            withPollStopCondition(PollStopCondition({ true }, "expired")) {
                client.getWorkflowById("independent").test().assertComplete().assertValue { it.id == "independent" }
            }
            assertEquals("/api/v2/workflow/independent", server.takeRequest(5, SECONDS)?.target)
        }
    }

    test("getWorkflowById decodes workflows with and without automatic rerun metadata") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = workflowJson("rerun", includeRerunMetadata = true)))
            server.enqueue(MockResponse(body = workflowJson("original")))

            val rerun = client.getWorkflowById("rerun").blockingSingle()
            assertEquals(2147483648L, rerun.pipelineNumber)
            assertEquals(1L, rerun.autoRerunNumber)
            assertEquals(5L, rerun.maxAutoReruns)
            assertEquals("/api/v2/workflow/rerun", server.takeRequest().target)

            val original = client.getWorkflowById("original").blockingSingle()
            assertEquals("original", original.id)
            assertNull(original.autoRerunNumber)
            assertNull(original.maxAutoReruns)
            assertEquals("/api/v2/workflow/original", server.takeRequest().target)
        }
    }

    listOf(
        "null",
        "{}",
        """{"items":null}""",
        """{"items":{}}""",
        """{"items":[null]}""",
        """{"items":[42]}""",
        """{"items":[],"next_page_token":false}""",
        """{"items":[],"next_page_token":42}""",
        """{"items":[],"next_page_token":[]}""",
        """{"items":[],"next_page_token":{}}"""
    ).forEach { body ->
        test("getPipelineWorkflows rejects $body") {
            MockWebServer().use { server ->
                server.enqueue(MockResponse(body = body))
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                client.getPipelineWorkflows("pipeline-id").test().assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    listOf("id", "status", "name", "project_slug", "created_at", "started_by").forEach { field ->
        val invalidValues = mutableMapOf("missing" to null, "null" to "null")
        if (field == "id" || field == "status") {
            invalidValues["empty"] = "\"\""
            invalidValues["blank"] = "\" \\t\""
        }
        invalidValues.forEach { (description, value) ->
            test("getPipelineWorkflows rejects a $description $field in a later workflow") {
                MockWebServer().use { server ->
                    val invalid = JsonParser.parseString(workflowJson("second")).asJsonObject
                    if (value == null) invalid.remove(field) else invalid.add(field, JsonParser.parseString(value))
                    server.enqueue(MockResponse(body = """{"items":[${workflowJson("first")},$invalid]}"""))
                    server.start()
                    val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                    client.getPipelineWorkflows("pipeline-id").test().assertFailure(JsonSyntaxException::class.java)
                }
            }
        }
    }

    mapOf(
        """{"items":[]}""" to null,
        """{"items":[],"next_page_token":null}""" to null,
        """{"items":[],"next_page_token":" a+/b== "}""" to " a+/b== "
    ).forEach { (body, token) ->
        test("getPipelineWorkflows preserves pagination for $body") {
            MockWebServer().use { server ->
                server.enqueue(MockResponse(body = body))
                server.start()
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                val page = client.getPipelineWorkflows("pipeline-id").blockingSingle()
                assertEquals(0, page.items.size)
                assertEquals(token, page.nextPageToken)
            }
        }
    }

    test("getPipelineWorkflows decodes workflows with and without automatic rerun metadata") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val rerunJson = workflowJson("rerun", includeRerunMetadata = true)
            val originalJson = workflowJson("original", statusJson = "\"future_status\"")
            server.enqueue(MockResponse(body = """{"items":[$rerunJson,$originalJson],"next_page_token":null}"""))

            val workflows = client.getPipelineWorkflows("pipeline-id").blockingSingle().items
            assertEquals(listOf("rerun", "original"), workflows.map { it.id })
            assertEquals(1L, workflows[0].autoRerunNumber)
            assertEquals(5L, workflows[0].maxAutoReruns)
            assertEquals("future_status", workflows[1].status)
            assertNull(workflows[1].autoRerunNumber)
            assertNull(workflows[1].maxAutoReruns)
            assertEquals("/api/v2/pipeline/pipeline-id/workflow", server.takeRequest().target)
        }
    }

    test("cancelWorkflow posts to the workflow cancel endpoint and decodes the response") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"message":"Workflow canceled."}"""))

            assertEquals("Workflow canceled.", client.cancelWorkflow("workflow-id").blockingSingle().message)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v2/workflow/workflow-id/cancel", request.target)
        }
    }

    test("approveJob posts to the approval request endpoint and decodes the response") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"message":"Job approved."}"""))

            val response = client.approveJob("workflow-id", "approval-request-id").blockingSingle()
            assertEquals("Job approved.", response.message)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v2/workflow/workflow-id/approve/approval-request-id", request.target)
        }
    }

    test("approveJob propagates the status and body when CircleCI rejects approval") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val body = """{"message":"Approval request not found."}"""
            server.enqueue(MockResponse(code = 404, body = body))

            client.approveJob("workflow-id", "missing-approval-request").test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})

private fun workflowJson(id: String, includeRerunMetadata: Boolean = false, statusJson: String? = "\"success\""): String {
    val rerunMetadata = if (includeRerunMetadata) """"auto_rerun_number": 1, "max_auto_reruns": 5,""" else ""
    val statusField = statusJson?.let { """"status": $it,""" }.orEmpty()
    return """
        {
          $rerunMetadata
          "id": "$id",
          "name": "build",
          "project_slug": "gh/example/project",
          $statusField
          "created_at": "2026-01-01T00:00:00Z",
          "stopped_at": "2026-01-01T00:01:00Z",
          "pipeline_id": "pipeline-id",
          "pipeline_number": 2147483648,
          "started_by": "user-id"
        }
    """.trimIndent()
}
