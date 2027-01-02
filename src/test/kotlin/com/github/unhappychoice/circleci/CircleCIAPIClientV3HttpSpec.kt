package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.request.TriggerRunRequest
import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.RunError
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.RunWarning
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

object CircleCIAPIClientV3HttpSpec : Spek({
    test("async V3 triggers encode after admission and replay the encoded body on a same-origin redirect") {
        withSerialIo { io ->
            val releaseSlot = CountDownLatch(1)
            withGatedTriggerServer(releaseSlot) { server, client ->
                val held = client.getRun(runId).test()
                try {
                    assertEquals("/api/v3/runs/$runId", server.takeRequest(5, SECONDS)?.url?.encodedPath)
                    val canceled = TriggerParameters()
                    val admitted = TriggerParameters()
                    val canceledCall = client.triggerRun(canceled.request).test()
                    val admittedCall = client.triggerRun(admitted.request).test()
                    try {
                        awaitIo(io)
                        assertEquals(0, canceled.entryReads.get())
                        assertEquals(0, admitted.entryReads.get())
                        canceledCall.dispose()
                        awaitIo(io)

                        releaseSlot.countDown()
                        held.awaitDone(5, SECONDS).assertValueCount(1).assertComplete().assertNoErrors()
                        admittedCall.awaitDone(5, SECONDS).assertValue { it.data.id == runId }
                            .assertComplete().assertNoErrors()
                        assertTriggerReplay(server)
                        assertEquals(1, admitted.entryReads.get())
                        assertEquals(0, canceled.entryReads.get())
                        canceledCall.assertEmpty()
                        assertEquals(3, server.requestCount)
                    } finally {
                        canceledCall.dispose()
                        admittedCall.dispose()
                    }
                } finally {
                    releaseSlot.countDown()
                    held.dispose()
                }
            }
        }
    }

    listOf(0, 1).forEach { initialNotFound ->
        test("the README trigger flow uses the first ended response after $initialNotFound HTTP 404 responses") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(createdRun())
                repeat(initialNotFound) { server.enqueue(MockResponse(code = 404)) }
                server.enqueue(run("ended", "\"succeeded\""))
                server.enqueue(MockResponse(code = 500))
                val client = server.client()
                val created = client.triggerRun(TriggerRunRequest(pipelineId)).blockingSingle()

                val firstStatus = awaitRunVisibility(client, created.data.id, retryDelay = Duration.ZERO)
                val result = awaitRunCompletion(client, created.data.id, firstStatus, pollInterval = 100.milliseconds, timeout = 5.seconds)

                assertSame(firstStatus, result)
                assertEquals("succeeded", result.data.attributes.currentOutcome)
                assertRequest(server.takeRequest(5, SECONDS)!!, "POST", "/api/v3/runs")
                repeat(initialNotFound + 1) {
                    assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs/$runId")
                }
                assertEquals(initialNotFound + 2, server.requestCount)
            }
        }
    }

    mapOf(
        "mismatched" to """"id":"other-run",""",
        "missing" to "",
        "blank" to """"id":"   ",""",
    ).forEach { (description, idField) ->
        listOf("ended", "queued").forEach { phase ->
            test("the README trigger flow rejects a $description ID on the first $phase response without polling") {
                MockWebServer().use { server ->
                    server.start()
                    server.enqueue(createdRun())
                    server.enqueue(MockResponse(
                        body = """{"data":{$idField"attributes":{"phase":"$phase","current_outcome":"succeeded"}}}"""
                    ))
                    server.enqueue(MockResponse(code = 500))
                    val client = server.client()
                    val created = client.triggerRun(TriggerRunRequest(pipelineId)).blockingSingle()

                    assertThrows(IllegalStateException::class.java) {
                        val firstStatus = awaitRunVisibility(client, created.data.id, retryDelay = Duration.ZERO)
                        awaitRunCompletion(client, created.data.id, firstStatus, 10.milliseconds, 5.seconds)
                    }
                    assertEquals(2, server.requestCount)
                }
            }
        }
    }

    test("the README trigger flow waits one polling interval after the first nonterminal response") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(createdRun())
            server.enqueue(run("queued", "null"))
            server.enqueue(run("ended", "\"succeeded\""))
            val client = server.client()
            val created = client.triggerRun(TriggerRunRequest(pipelineId)).blockingSingle()
            val firstStatus = awaitRunVisibility(client, created.data.id, retryDelay = Duration.ZERO)
            val pollInterval = 100.milliseconds
            val startedAt = System.nanoTime()
            val timedClient = object : CircleCIAPIClientV3 by client {
                override fun getRun(id: String) = forwardRunPoll(id) {
                    assertTrue(System.nanoTime() - startedAt >= pollInterval.inWholeNanoseconds)
                    client.getRun(id)
                }
            }

            val result = awaitRunCompletion(timedClient, created.data.id, firstStatus, pollInterval, timeout = 5.seconds)

            assertEquals("ended", result.data.attributes.phase)
            assertEquals("succeeded", result.data.attributes.currentOutcome)
            assertEquals(3, server.requestCount)
        }
    }

    mapOf(404 to 5, 429 to 1).forEach { (status, attempts) ->
        test("the README visibility check propagates HTTP $status after $attempts lookups") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(createdRun())
                repeat(5) { server.enqueue(MockResponse(code = status)) }
                val client = server.client()
                val created = client.triggerRun(TriggerRunRequest(pipelineId)).blockingSingle()

                val error = assertThrows(HttpException::class.java) {
                    awaitRunVisibility(client, created.data.id, retryDelay = Duration.ZERO)
                }

                assertEquals(status, error.code())
                assertEquals(1 + attempts, server.requestCount)
            }
        }
    }

    test("rejects an invalid bearer token without revealing it") {
        val error = assertThrows(IllegalArgumentException::class.java) {
            CircleCIAPIClient("secret-test-token\n").clientV3()
        }
        assertEquals("CircleCI API token contains invalid header characters", error.message)
    }

    mapOf(
        "{}" to TriggerRunRequest(pipelineId),
        """{"config":{"branch":"main"}}""" to TriggerRunRequest(pipelineId, config = TriggerRunRequest.Ref(branch = "main")),
        """{"checkout":{"tag":"v1"}}""" to TriggerRunRequest(pipelineId, checkout = TriggerRunRequest.Ref(tag = "v1")),
        """{"config":{"branch":"main"},"checkout":{"tag":"v2"}}""" to TriggerRunRequest(
            pipelineId,
            config = TriggerRunRequest.Ref(branch = "main"),
            checkout = TriggerRunRequest.Ref(tag = "v2")
        )
    ).forEach { (attributes, request) ->
        test("triggers a run with attributes $attributes") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(createdRun())
                val response = server.client().triggerRun(request).blockingSingle()

                assertEquals(runId, response.data.id)
                assertEquals(projectId, response.data.references?.project?.id)
                val recorded = server.takeRequest(5, SECONDS)!!
                assertRequest(recorded, "POST", "/api/v3/runs")
                val expected = """{"data":{"attributes":$attributes,"references":{"pipeline":{"id":"$pipelineId"}}}}"""
                assertEquals(JsonParser.parseString(expected), JsonParser.parseString(requireNotNull(recorded.body).utf8()))
            }
        }
    }

    test("triggerRun exposes the HTTP status and body when the pipeline is not found") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Pipeline not found"}"""
            server.enqueue(MockResponse(code = 404, body = body))

            server.client().triggerRun(TriggerRunRequest(pipelineId)).test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
            assertRequest(server.takeRequest(5, SECONDS)!!, "POST", "/api/v3/runs")
        }
    }

    listOf("omitted" to "", "null" to ""","references":null""").forEach { (scenario, field) ->
        test("triggerRun accepts a run ID with $scenario references") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(code = 201, body = """{"data":{"id":"$runId"$field}}"""))

                val response = server.client().triggerRun(TriggerRunRequest(pipelineId)).blockingSingle()

                assertEquals(runId, response.data.id)
                assertNull(response.data.references)
            }
        }
    }

    listOf(
        "[]",
        "{}",
        """{"project":null}""",
        """{"project":{}}""",
        """{"project":{"id":null}}""",
        """{"project":{"id":""}}""",
        """{"project":{"id":"  "}}""",
        """{"project":{"id":123}}""",
        """{"project":{"id":true}}""",
        """{"project":{"id":[]}}""",
        """{"project":{"id":{}}}"""
    ).forEach { references ->
        test("run creation and both listings reject invalid project references in $references") {
            MockWebServer().use { server ->
                server.start()
                val run = """
                    {"id":"$runId","attributes":{"phase":"queued","number":1,
                    "created_at":"2026-11-18T00:00:00Z"},"references":$references}
                """.trimIndent()
                server.enqueue(MockResponse(code = 201, body = """{"data":$run}"""))
                repeat(2) { server.enqueue(MockResponse(body = """{"data":[$run],"page":{}}""")) }
                val client = server.client()

                client.triggerRun(TriggerRunRequest(pipelineId)).test().assertFailure(JsonSyntaxException::class.java)
                client.listProjectRuns(projectId).test().assertFailure(JsonSyntaxException::class.java)
                client.listMyRuns().test().assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    listOf(
        "null",
        "{}",
        """{"data":null}""",
        """{"data":[]}""",
        """{"data":{}}""",
        """{"data":{"id":null}}""",
        """{"data":{"id":""}}""",
        """{"data":{"id":"  "}}""",
        """{"data":{"id":123}}""",
        """{"data":{"id":true}}""",
        """{"data":{"id":[]}}""",
        """{"data":{"id":{}}}"""
    ).forEach { body ->
        test("triggerRun rejects a creation response without a usable run ID in $body") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(code = 201, body = body))

                server.client().triggerRun(TriggerRunRequest(pipelineId)).test()
                    .assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    test("rejects refs with both branch and tag or neither") {
        assertThrows(IllegalArgumentException::class.java) { TriggerRunRequest.Ref(branch = "main", tag = "v1") }
        assertThrows(IllegalArgumentException::class.java) { TriggerRunRequest.Ref() }
    }

    listOf("""{"config":{}}""", """{"checkout":{"branch":"main","tag":"v1"}}""").forEach { attributes ->
        test("triggerRun rejects invalid references during decoding of $attributes") {
            val json = """{"data":{"attributes":$attributes,"references":{"pipeline":{"id":"$pipelineId"}}}}"""
            assertThrows(IllegalArgumentException::class.java) { Gson().fromJson(json, TriggerRunRequest::class.java) }
        }
    }

    mapOf(
        "mixed references" to """{"config":{"branch":"main"},"checkout":{"tag":"v1"}}""",
        "numeric parameters" to """{"parameters":{"retries":2,"marker":9007199254740993,"threshold":0.1234567890123456789}}""",
        "omitted parameters" to "{}"
    ).forEach { (description, attributes) ->
        test("triggerRun preserves $description after decoding") {
            val json = """{"data":{"attributes":$attributes,"references":{"pipeline":{"id":"$pipelineId"}}}}"""
            val request = Gson().fromJson(json, TriggerRunRequest::class.java)
            MockWebServer().use { server ->
                server.start()
                server.enqueue(createdRun())
                server.client().triggerRun(request).blockingSingle()

                val recorded = server.takeRequest(5, SECONDS)!!
                assertEquals(json, requireNotNull(recorded.body).utf8())
            }
        }
    }

    listOf("branch" to "main", "tag" to "v1.0.0").forEach { (field, value) ->
        test("serializes config, checkout, parameters, and project scope for $field and $value") {
            val selection = TriggerRunRequest.Ref(
                branch = value.takeIf { field == "branch" },
                tag = value.takeIf { field == "tag" }
            )
            MockWebServer().use { server ->
                server.start()
                server.enqueue(createdRun())
                val request = TriggerRunRequest(
                    pipelineId,
                    config = selection,
                    checkout = selection,
                    parameters = mapOf("deploy" to true, "retries" to 2, "environment" to "staging")
                )
                server.client().triggerRun(request, projectId = projectId).blockingSingle()

                val recorded = server.takeRequest(5, SECONDS)!!
                assertRequest(recorded, "POST", "/api/v3/runs?filter%5Bproject_id%5D=$projectId")
                val expected = """
                    {"data":{"attributes":{"config":{"$field":"$value"},"checkout":{"$field":"$value"},
                    "parameters":{"deploy":true,"retries":2,"environment":"staging"}},
                    "references":{"pipeline":{"id":"$pipelineId"}}}}
                """.trimIndent()
                assertEquals(JsonParser.parseString(expected), JsonParser.parseString(requireNotNull(recorded.body).utf8()))
            }
        }
    }

    test("decodes run details including a number larger than Int.MAX_VALUE") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(run("ended", "\"succeeded\""))
            val response = server.client().getRun(runId).blockingSingle()

            assertEquals(runId, response.data.id)
            assertEquals("ended", response.data.attributes.phase)
            assertEquals("succeeded", response.data.attributes.currentOutcome)
            assertEquals(2147483648L, response.data.attributes.number)
            assertEquals("2026-11-30T00:00:00Z", response.data.attributes.createdAt)
            assertNull(response.data.branch)
            assertNull(response.data.tag)
            assertNull(response.data.revision)
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs/$runId")
        }
    }

    test("rejects a pipeline number above Long.MAX_VALUE in run details and listings") {
        MockWebServer().use { server ->
            server.start()
            val attributes = """{"phase":"ended","created_at":"2026-11-30T00:00:00Z","number":9223372036854775808}"""
            val run = """{"id":"$runId","attributes":$attributes}"""
            server.enqueue(MockResponse(body = """{"data":$run}"""))
            repeat(2) { server.enqueue(MockResponse(body = """{"data":[$run],"page":{}}""")) }
            val client = server.client()

            client.getRun(runId).test().assertFailure(JsonSyntaxException::class.java)
            client.listProjectRuns(projectId).test().assertFailure(JsonSyntaxException::class.java)
            client.listMyRuns().test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("ignores workflows in run details") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse(body = """{"data":{"id":"run-1","attributes":{"phase":"ended","workflows":[]}}}""")
            )

            val response = server.client().getRun("run-1").blockingSingle()

            assertEquals("run-1", response.data.id)
            assertEquals("ended", response.data.attributes.phase)
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs/run-1")
        }
    }

    test("preserves tag and revision in list and detail responses") {
        MockWebServer().use { server ->
            server.start()
            val vcs = """{"tag":"v2.0.0","revision":"abc123"}"""
            server.enqueue(runPage(vcs, "{}"))
            server.enqueue(MockResponse(body = """
                {"data":{"id":"$runId","attributes":{"phase":"ended","current_outcome":"succeeded"},
                "references":{"event":{"attributes":{"vcs":$vcs}}}}}
            """.trimIndent()))
            val client = server.client()
            val summary = client.listMyRuns().blockingSingle().data.first()
            val detail = client.getRun(runId).blockingSingle().data

            assertEquals("v2.0.0", summary.tag)
            assertEquals("abc123", summary.revision)
            assertNull(summary.branch)
            assertEquals("v2.0.0", detail.tag)
            assertEquals("abc123", detail.revision)
            assertNull(detail.branch)
        }
    }

    mapOf(
        "missing event" to "{}",
        "missing event attributes" to """{"event":{}}""",
        "missing VCS refs" to """{"event":{"attributes":{}}}"""
    ).forEach { (scenario, references) ->
        test("returns null VCS refs in run details with $scenario") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """
                    {"data":{"id":"$runId","attributes":{"phase":"queued"},"references":$references}}
                """.trimIndent()))
                val detail = server.client().getRun(runId).blockingSingle().data

                assertEquals(RunResponse.Attributes("queued", null), detail.attributes)
                assertNull(detail.branch)
                assertNull(detail.tag)
                assertNull(detail.revision)
            }
        }
    }

    test("decodes a queued run with a null outcome") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(run("queued", "null"))
            val response = server.client().getRun(runId).blockingSingle()

            assertEquals("queued", response.data.attributes.phase)
            assertNull(response.data.attributes.currentOutcome)
        }
    }

    test("decodes the same run attributes in details and listings") {
        val createdAt = "2026-11-30T00:00:00Z"
        val attributes = """
            {"phase":"ended","current_outcome":"errored","created_at":"$createdAt","number":2147483648,
             "errors":$diagnosticErrorsJson,"warnings":$diagnosticWarningsJson}
        """.trimIndent()
        MockWebServer().use { server ->
            server.start()
            val run = """{"id":"$runId","attributes":$attributes}"""
            server.enqueue(MockResponse(body = """{"data":$run}"""))
            server.enqueue(MockResponse(body = """{"data":[$run],"page":{}}"""))
            val client = server.client()

            assertEquals(
                RunResponse.Attributes("ended", "errored", diagnosticErrors, diagnosticWarnings, createdAt, 2147483648L),
                client.getRun(runId).blockingSingle().data.attributes
            )
            assertEquals(
                RunListResponse.Attributes("ended", "errored", createdAt, 2147483648L, diagnosticErrors, diagnosticWarnings),
                client.listProjectRuns(projectId).blockingSingle().data.single().attributes
            )
        }
    }

    test("decodes diagnostic errors for an errored run") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(run("ended", "\"errored\"", diagnosticErrorsJson))
            val attributes = server.client().getRun(runId).blockingSingle().data.attributes

            val expected = RunResponse.Attributes(
                "ended", "errored", diagnosticErrors,
                createdAt = "2026-11-30T00:00:00Z", number = 2147483648L
            )
            assertEquals(expected, attributes)
        }
    }

    test("decodes diagnostic errors in project run listings") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(runPage("null", "{}", diagnosticErrorsJson))
            val response = server.client().listProjectRuns(projectId).blockingSingle()

            val attributes = response.data.first().attributes
            assertEquals(2147483648L, attributes.number)
            assertEquals(diagnosticErrors, attributes.errors)
        }
    }

    listOf(null, "null", "[]").forEach { errors ->
        test("decodes run details and listings with ${errors ?: "omitted"} diagnostic errors") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(run("queued", "null", errors))
                server.enqueue(runPage("null", "{}", errors))
                val client = server.client()
                val expected = emptyList<RunError>().takeIf { errors == "[]" }

                assertEquals(expected, client.getRun(runId).blockingSingle().data.attributes.errors)
                assertEquals(expected, client.listProjectRuns(projectId).blockingSingle().data.first().attributes.errors)
            }
        }
    }

    listOf(
        Triple("populated", diagnosticWarningsJson, diagnosticWarnings),
        Triple("omitted", null, null),
        Triple("null", "null", null),
        Triple("empty", "[]", emptyList<RunWarning>())
    ).forEach { (scenario, warnings, expected) ->
        test("decodes run details and listings with $scenario warnings") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(run("ended", "\"succeeded\"", warnings = warnings))
                server.enqueue(runPage("null", "{}", warnings = warnings))
                val client = server.client()

                assertEquals(expected, client.getRun(runId).blockingSingle().data.attributes.warnings)
                assertEquals(expected, client.listProjectRuns(projectId).blockingSingle().data.first().attributes.warnings)
            }
        }
    }

    listOf("errors", "warnings").forEach { field ->
        listOf(
            Triple("missing type", """{"message":"Invalid workflow"}""", ".type"),
            Triple("null type", """{"type":null,"message":"Invalid workflow"}""", ".type"),
            Triple("missing message", """{"type":"config"}""", ".message"),
            Triple("null message", """{"type":"config","message":null}""", ".message"),
            Triple("null entry", "null", "")
        ).forEach { (scenario, entry, suffix) ->
            test("rejects $field with a $scenario in run details, polling and listings") {
                MockWebServer().use { server ->
                    server.start()
                    val entries = """[{"type":"config","message":"First"},$entry]"""
                    val errors = entries.takeIf { field == "errors" }
                    val warnings = entries.takeIf { field == "warnings" }
                    repeat(2) { server.enqueue(run("ended", "\"errored\"", errors, warnings)) }
                    server.enqueue(runPage("null", "{}", errors, warnings))
                    val client = server.client()
                    val invalid = { error: Throwable ->
                        error is JsonSyntaxException && error.message?.contains("$field[1]$suffix") == true
                    }

                    client.getRun(runId).test().assertNoValues().assertError(invalid)
                    client.waitForRun(runId, 1.milliseconds, 5.seconds).test()
                        .awaitDone(5, SECONDS).assertNoValues().assertError(invalid)
                    client.listProjectRuns(projectId).test().assertNoValues().assertError(invalid)
                    assertEquals(3, server.requestCount)
                }
            }
        }
    }

    listOf(
        Triple("populated", workflowSummaryJson(validWorkflow), workflowSummary),
        Triple("truncated with no items", workflowSummaryJson(""), workflowSummary.copy(items = emptyList())),
        Triple(
            "empty",
            """{"items":[],"count_by_phase":{},"count_by_outcome":{},"total_count":0,"is_truncated":false}""",
            RunListResponse.WorkflowSummary(emptyList(), emptyMap(), emptyMap(), 0, false)
        ),
        Triple("null", "null", null),
        Triple("omitted", null, null)
    ).forEach { (scenario, workflows, expected) ->
        test("decodes $scenario workflows in project and authenticated user run listings") {
            MockWebServer().use { server ->
                server.start()
                repeat(2) { server.enqueue(runPage("null", "{}", workflows = workflows)) }
                val client = server.client()

                assertEquals(expected, client.listProjectRuns(projectId).blockingSingle().data.first().attributes.workflows)
                assertEquals(expected, client.listMyRuns().blockingSingle().data.first().attributes.workflows)
            }
        }
    }

    listOf(
        "null",
        "{}",
        """{"id":null}""",
        """{"id":""}""",
        """{"id":"  "}""",
        """{"id":123}""",
        """{"id":true}""",
        """{"id":[]}""",
        """{"id":{}}"""
    ).forEach { item ->
        test("both run listings reject workflow entry $item after a valid entry") {
            MockWebServer().use { server ->
                server.start()
                val workflows = workflowSummaryJson("$validWorkflow,$item")
                repeat(2) { server.enqueue(runPage("null", "{}", workflows = workflows)) }
                val client = server.client()

                client.listProjectRuns(projectId).test().assertFailure(JsonSyntaxException::class.java)
                client.listMyRuns().test().assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    listOf("items", "count_by_phase", "count_by_outcome", "total_count", "is_truncated").forEach { field ->
        listOf("omitted", "null").forEach { scenario ->
            test("both run listings reject workflows with $scenario $field") {
                val workflows = JsonParser.parseString(workflowSummaryJson(validWorkflow)).asJsonObject
                if (scenario == "omitted") workflows.remove(field) else workflows.add(field, null)
                MockWebServer().use { server ->
                    server.start()
                    repeat(2) { server.enqueue(runPage("null", "{}", workflows = workflows.toString())) }
                    val client = server.client()

                    listOf(client.listProjectRuns(projectId), client.listMyRuns()).forEach { listing ->
                        listing.test().assertNoValues().assertNotComplete().assertError { error ->
                            error is JsonSyntaxException && error.message == "Expected $field in workflow summary"
                        }
                    }
                }
            }
        }
    }

    test("getRun exposes the HTTP status and body when rate limited") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Rate limit exceeded"}"""
            server.enqueue(MockResponse(code = 429, body = body))

            server.client().getRun(runId).test().assertNoValues().assertNotComplete().assertError { error ->
                error is HttpException && error.code() == 429 && error.response()?.errorBody()?.string() == body
            }
        }
    }

    test("getRun rejects a success response with non-object run attributes") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"data":{"id":"$runId","attributes":[]}}"""))

            server.client().getRun(runId).test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    listOf("false", "42").forEach { phaseJson ->
        test("waitForRun rejects phase $phaseJson after one request") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """{"data":{"id":"$runId","attributes":{"phase":$phaseJson}}}"""))
                server.enqueue(run("ended", "null"))

                server.client().waitForRun(runId, 1.milliseconds, 5.seconds)
                    .test().awaitDone(5, SECONDS).assertFailure(JsonSyntaxException::class.java)
                assertEquals(1, server.requestCount)
            }
        }
    }

    test("waits for a run to end through the v3 HTTP client") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(run("false", "null"))
            server.enqueue(run("started", "\"failed\""))
            server.enqueue(run("ended", "\"errored\"", diagnosticErrorsJson))
            val attributes = RunResponse.Attributes(
                "ended", "errored", diagnosticErrors,
                createdAt = "2026-11-30T00:00:00Z", number = 2147483648L
            )
            val expected = RunResponse(RunResponse.Data(runId, attributes))

            server.client().waitForRun(runId, 1.milliseconds, 5.seconds)
                .test()
                .awaitDone(5, SECONDS)
                .assertResult(expected)
            repeat(3) {
                assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs/$runId")
            }
            assertEquals(3, server.requestCount)
        }
    }

    listOf(
        "data" to """{"page":{}}""",
        "data" to """{"data":null,"page":{}}""",
        "page" to """{"data":[]}""",
        "page" to """{"data":[],"page":null}"""
    ).forEach { (field, body) ->
        test("all V3 listings reject $body and identify the invalid $field field") {
            MockWebServer().use { server ->
                server.start()
                val client = server.client()
                listOf(
                    client.listOrganizationProjects(organizationId),
                    client.listFollowedProjects(),
                    client.listProjectRuns(projectId),
                    client.listMyRuns()
                ).forEach { listing ->
                    server.enqueue(MockResponse(body = body))
                    listing.test().assertNoValues().assertNotComplete().assertError { error ->
                        error is JsonSyntaxException && error.message.orEmpty().contains(field)
                    }
                }
            }
        }
    }

    test("rejects a null project in a project listing") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"data":[null],"page":{}}"""))

            server.client().listFollowedProjects().test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    listOf(
        "omitted attributes" to null,
        "null attributes" to "null",
        "omitted is_followed" to """{"name":"my-project"}""",
        "null is_followed" to """{"name":"my-project","is_followed":null}""",
        "string is_followed" to """{"name":"my-project","is_followed":"false"}"""
    ).forEach { (scenario, attributes) ->
        test("both project listings reject $scenario") {
            MockWebServer().use { server ->
                server.start()
                repeat(2) { server.enqueue(projectPageWithAttributes(attributes, "{}")) }
                val client = server.client()

                listOf(client.listOrganizationProjects(organizationId), client.listFollowedProjects()).forEach { listing ->
                    listing.test().assertNoValues().assertError {
                        it is JsonSyntaxException && it.message.orEmpty().contains("is_followed")
                    }
                }
            }
        }
    }

    listOf(
        "attributes.name is omitted" to """{"is_followed":true}""",
        "attributes.name is null" to """{"name":null,"is_followed":true}""",
        "attributes.name is 42" to """{"name":42,"is_followed":true}""",
        "attributes.name is true" to """{"name":true,"is_followed":true}""",
        "attributes.name is {}" to """{"name":{},"is_followed":true}""",
        "attributes.name is []" to """{"name":[],"is_followed":true}"""
    ).forEach { (description, attributes) ->
        test("rejects project listings when $description") {
            MockWebServer().use { server ->
                server.start()
                val client = server.client()
                val listings = listOf(client.listOrganizationProjects(organizationId), client.listFollowedProjects())
                listings.forEach { listing ->
                    server.enqueue(projectPageWithAttributes(attributes, page = "{}"))

                    listing.test().assertNoValues().assertNotComplete().assertError { error ->
                        error is JsonSyntaxException && error.message.orEmpty().contains("project name")
                    }
                }
            }
        }
    }

    test("round-trips a project summary through Gson") {
        val gson = Gson()
        val project = expectedProject(isFollowed = true)

        assertEquals(project, gson.fromJson(gson.toJson(project), ProjectListResponse.ProjectSummary::class.java))
    }

    test("lists organization projects and retains the organization filter on the next page") {
        MockWebServer().use { server ->
            server.start()
            val cursor = "org+/="
            server.enqueue(projectPage(isFollowed = false, page = """{"next":"$cursor"}"""))
            server.enqueue(MockResponse(body = """{"data":[],"page":{}}"""))
            val client = server.client()
            val first = client.listOrganizationProjects(organizationId).blockingSingle()
            val path = "/api/v3/projects?filter%5Borg_id%5D=$organizationId"

            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", path)
            assertEquals(listOf(expectedProject(isFollowed = false)), first.data)
            assertEquals(ProjectListResponse.Page(cursor, null), first.page)

            val second = client.listOrganizationProjects(organizationId, cursor = first.page.next).blockingSingle()
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "$path&page%5Bcursor%5D=org%2B%2F%3D")
            assertEquals(emptyList<ProjectListResponse.ProjectSummary>(), second.data)
            assertEquals(ProjectListResponse.Page(null, null), second.page)
        }
    }

    test("rejects null entries in project listings") {
        val error = assertThrows(JsonSyntaxException::class.java) {
            Gson().fromJson("""{"data":[null],"page":{}}""", ProjectListResponse::class.java)
        }

        assertTrue(error.message.orEmpty().contains("project ID"))
    }

    test("round trips project summaries with their original IDs") {
        val gson = Gson()
        val project = expectedProject(isFollowed = true)
        val json = gson.toJsonTree(project)

        assertEquals(projectId, json.asJsonObject["id"].asString)
        assertEquals(project, gson.fromJson(json, ProjectListResponse.ProjectSummary::class.java))
    }

    listOf(null, "null", "\"\"", "\"   \"", "123", "true", "{}", "[]").forEach { id ->
        test("rejects ${id ?: "missing"} project IDs in organization and followed project listings") {
            MockWebServer().use { server ->
                server.start()
                repeat(2) { server.enqueue(projectPage(isFollowed = true, page = "{}", id = id)) }
                val client = server.client()

                listOf(client.listOrganizationProjects(organizationId), client.listFollowedProjects()).forEach { listing ->
                    listing.test().assertNoValues().assertError {
                        it is JsonSyntaxException && it.message.orEmpty().contains("project ID")
                    }
                }
            }
        }
    }

    test("lists followed projects without default pagination parameters") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(projectPage(isFollowed = true, page = "{}"))

            val client = server.client()
            val response = client.listFollowedProjects().blockingSingle()

            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/projects?filter%5Bfollowing%5D=true")
            assertEquals(listOf(expectedProject(isFollowed = true)), response.data)
            assertEquals(ProjectListResponse.Page(null, null), response.page)

            server.enqueue(MockResponse(body = """{"data":[],"page":{}}"""))
            client.listProjectRuns(response.data.single().copy().id).blockingSingle()
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs?filter%5Bproject_id%5D=$projectId")
        }
    }

    test("lists followed projects and sends the next cursor with the same filter") {
        MockWebServer().use { server ->
            server.start()
            val cursor = "next+/%2F=&? #"
            server.enqueue(projectPage(isFollowed = true, page = """{"next":"$cursor","prev":null}"""))
            server.enqueue(MockResponse(body = """{"data":[],"page":{"next":null,"prev":"back"}}"""))
            val client = server.client()
            val first = client.listFollowedProjects(pageSize = 5).blockingSingle()
            val path = "/api/v3/projects?filter%5Bfollowing%5D=true&page%5Blimit%5D=5"

            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", path)
            assertEquals(listOf(expectedProject(isFollowed = true)), first.data)
            assertEquals(ProjectListResponse.Page(cursor, null), first.page)

            val second = client.listFollowedProjects(pageSize = 5, cursor = first.page.next).blockingSingle()
            val request = server.takeRequest(5, SECONDS)!!
            assertRequest(request, "GET", "$path&page%5Bcursor%5D=next%2B%2F%252F%3D%26%3F%20%23")
            assertEquals(cursor, request.url.queryParameter("page[cursor]"))
            assertEquals(emptyList<ProjectListResponse.ProjectSummary>(), second.data)
            assertEquals(ProjectListResponse.Page(null, "back"), second.page)
        }
    }

    test("the README listing flow prints the first run outcome with one request on the last page") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(runPage("""{"branch":"main"}""", "{}", firstOutcome = "succeeded"))
            server.enqueue(MockResponse(code = 404))
            val v3 = server.client()
            val output = mutableListOf<String>()

            // Mirror the README listing example and capture its output.
            fun println(line: String) {
                output.add(line)
            }
            val firstPage = v3.listProjectRuns(projectId, pageSize = 10).blockingSingle()
            firstPage.data.forEach { summary ->
                println("${summary.id}: ${summary.attributes.phase} (${summary.branch})")
            }
            firstPage.data.firstOrNull()?.let { selected ->
                println("${selected.id}: ${selected.attributes.currentOutcome}")
            }
            val nextPage = firstPage.page.next?.let { cursor ->
                v3.listProjectRuns(projectId, pageSize = 10, cursor = cursor).blockingSingle()
            }

            assertEquals("$runId: succeeded", output.last())
            assertNull(nextPage)
            assertEquals(1, server.requestCount)
            val path = "/api/v3/runs?filter%5Bproject_id%5D=$projectId&page%5Blimit%5D=10"
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", path)
        }
    }

    listOf(
        "missing" to "",
        "null" to """"id":null,""",
        "empty" to """"id":"",""",
        "blank" to """"id":"  ",""",
        "numeric" to """"id":123,""",
        "boolean" to """"id":true,"""
    ).forEach { (scenario, idField) ->
        test("both run listings reject a $scenario ID after a valid run") {
            MockWebServer().use { server ->
                server.start()
                val attributes = """{"phase":"ended","created_at":"2026-01-01T00:00:00Z","number":1}"""
                val body = """
                    {"data":[{"id":"$runId","attributes":$attributes},
                    {${idField}"attributes":$attributes}],"page":{}}
                """.trimIndent()
                val client = server.client()
                listOf(client.listProjectRuns(projectId), client.listMyRuns()).forEach { response ->
                    server.enqueue(MockResponse(body = body))
                    val error = assertThrows(JsonSyntaxException::class.java) { response.blockingSingle() }
                    assertEquals("Expected a nonblank string run ID", error.message)
                }
            }
        }
    }

    test("lists project runs and follows the opaque next cursor") {
        MockWebServer().use { server ->
            server.start()
            val cursor = "a+/=%2F&? #"
            server.enqueue(runPage("""{"branch":"main","revision":"abc123"}""", """{"next":"$cursor","prev":null}"""))
            server.enqueue(MockResponse(body = """{"data":[],"page":{"next":null,"prev":"back"}}"""))
            val client = server.client()
            val first = client.listProjectRuns(projectId).blockingSingle()
            assertEquals(listOf(runId, previousRunId), first.data.map { it.id })
            assertEquals(listOf(2147483648L, 0L), first.data.map { it.attributes.number })
            val summary = first.data.first()
            assertEquals(
                RunListResponse.Attributes("queued", null, "2026-11-18T00:00:00Z", 2147483648L),
                summary.attributes
            )
            assertEquals(projectId, summary.references?.project?.id)
            assertEquals("main", summary.branch)
            assertEquals("abc123", summary.revision)
            assertEquals(cursor, first.page.next)
            assertNull(first.page.prev)

            val path = "/api/v3/runs?filter%5Bproject_id%5D=$projectId"
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", path)
            val second = client.listProjectRuns(projectId, pageSize = 10, cursor = first.page.next).blockingSingle()
            val request = server.takeRequest(5, SECONDS)!!
            assertRequest(request, "GET", "$path&page%5Blimit%5D=10&page%5Bcursor%5D=a%2B%2F%3D%252F%26%3F%20%23")
            assertEquals(cursor, request.url.queryParameter("page[cursor]"))
            assertEquals(emptyList<Any>(), second.data)
            assertNull(second.page.next)
            assertEquals("back", second.page.prev)
        }
    }

    test("lists the authenticated user's runs without default pagination parameters") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(runPage("null", "{}"))
            val response = server.client().listMyRuns().blockingSingle()

            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs?filter%5Buser_id%5D=me")
            assertNull(response.data.first().branch)
            assertNull(response.data.first().tag)
            assertNull(response.data.first().revision)
            assertNull(response.page.next)
        }
    }

    listOf("omitted" to "", "null" to ""","attributes":null""").forEach { (scenario, attributesField) ->
        test("both run listings reject $scenario attributes") {
            MockWebServer().use { server ->
                server.start()
                val body = """{"data":[{"id":"$runId"$attributesField}],"page":{}}"""
                val client = server.client()

                listOf(client.listProjectRuns(projectId), client.listMyRuns()).forEach { response ->
                    server.enqueue(MockResponse(body = body))
                    response.test().assertNoValues().assertError {
                        it is JsonSyntaxException && it.message == "Expected attributes in run listing entry"
                    }
                }
            }
        }
    }

    val projectOnly = RunListResponse.References(null, RunListResponse.Project(projectId))
    val emptyEvent = projectOnly.copy(event = RunListResponse.Event(null))
    listOf(
        Triple("omitted references", "", null),
        Triple("null references", ""","references":null""", null),
        Triple("omitted event", ""","references":{"project":{"id":"$projectId"}}""", projectOnly),
        Triple("null event", ""","references":{"project":{"id":"$projectId"},"event":null}""", projectOnly),
        Triple("omitted event attributes", ""","references":{"project":{"id":"$projectId"},"event":{}}""", emptyEvent),
        Triple("null event attributes", ""","references":{"project":{"id":"$projectId"},"event":{"attributes":null}}""", emptyEvent)
    ).forEach { (scenario, referencesField, expectedReferences) ->
        test("copies runs and returns null VCS refs for $scenario in both run listings") {
            MockWebServer().use { server ->
                server.start()
                val body = """
                    {"data":[{"id":"$runId","attributes":{"phase":"queued","number":1,
                    "created_at":"2026-11-18T00:00:00Z"}$referencesField}],"page":{}}
                """.trimIndent()
                repeat(2) { server.enqueue(MockResponse(body = body)) }
                val client = server.client()

                listOf(client.listProjectRuns(projectId), client.listMyRuns()).forEach { response ->
                    val summary = response.blockingSingle().data.single()
                    val copy = summary.copy()
                    assertEquals(summary, copy)
                    assertEquals(summary.hashCode(), copy.hashCode())
                    assertNull(summary.branch)
                    assertNull(summary.tag)
                    assertNull(summary.revision)
                    assertEquals(expectedReferences, summary.references?.copy())
                    assertEquals(expectedReferences?.event, summary.references?.event?.copy())
                }
            }
        }
    }

    test("follows the next cursor while retaining the authenticated user filter") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(runPage("null", """{"next":"next+/="}"""))
            server.enqueue(MockResponse(body = """{"data":[],"page":{}}"""))
            val client = server.client()
            val first = client.listMyRuns(pageSize = 5).blockingSingle()
            assertEquals(listOf(runId, previousRunId), first.data.map { it.id })
            assertEquals(listOf(2147483648L, 0L), first.data.map { it.attributes.number })
            assertEquals("next+/=", first.page.next)
            val path = "/api/v3/runs?filter%5Buser_id%5D=me&page%5Blimit%5D=5"
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", path)

            val second = client.listMyRuns(pageSize = 5, cursor = first.page.next).blockingSingle()
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "$path&page%5Bcursor%5D=next%2B%2F%3D")
            assertEquals(emptyList<Any>(), second.data)
            assertNull(second.page.next)
        }
    }

    test("delivers v3 responses asynchronously when created with the async factory") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(run("ended", "\"succeeded\""))
            val subscribingThread = Thread.currentThread()
            val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString()).clientV3()
            val attributes = RunResponse.Attributes("ended", "succeeded", createdAt = "2026-11-30T00:00:00Z", number = 2147483648L)
            val expected = RunResponse(RunResponse.Data(runId, attributes))

            client.getRun(runId)
                .doOnNext { assertNotSame(subscribingThread, Thread.currentThread()) }
                .test()
                .awaitDone(5, SECONDS)
                .assertResult(expected)
            assertRequest(server.takeRequest(5, SECONDS)!!, "GET", "/api/v3/runs/$runId")
        }
    }
})

private const val organizationId = "44444444-4444-4444-8444-444444444444"
private const val pipelineId = "11111111-1111-4111-8111-111111111111"
private const val projectId = "22222222-2222-4222-8222-222222222222"
private const val runId = "33333333-3333-4333-8333-333333333333"
private const val previousRunId = "55555555-5555-4555-8555-555555555555"

private val diagnosticErrorsJson = """
    [
      {"type":"config","message":"Invalid workflow\nJob missing"},
      {"type":"checkout","message":"Revision unavailable"}
    ]
""".trimIndent()

private val diagnosticErrors = listOf(
    RunError("config", "Invalid workflow\nJob missing"),
    RunError("checkout", "Revision unavailable")
)

private val diagnosticWarningsJson = """
    [
      {"type":"config","message":"Check the configuration","description":"Update the config","url":"https://example.com/config"},
      {"type":"checkout","message":"Check the revision","description":null,"url":null},
      {"type":"pipeline","message":"Check the pipeline"}
    ]
""".trimIndent()

private val diagnosticWarnings = listOf(
    RunWarning("config", "Check the configuration", "Update the config", "https://example.com/config"),
    RunWarning("checkout", "Check the revision"),
    RunWarning("pipeline", "Check the pipeline")
)

private fun expectedProject(isFollowed: Boolean) = ProjectListResponse.ProjectSummary(
    projectId,
    ProjectListResponse.Attributes("my-project", isFollowed),
    ProjectListResponse.References(
        ProjectListResponse.Organization(organizationId, ProjectListResponse.OrganizationAttributes("my-org"))
    )
)

private fun projectPage(isFollowed: Boolean, page: String, id: String? = "\"$projectId\"") =
    projectPageWithAttributes("""{"name": "my-project", "is_followed": $isFollowed}""", page, id)

private fun projectPageWithAttributes(attributes: String?, page: String, id: String? = "\"$projectId\"") = MockResponse(
    body = """
        {
          "data": [{
            ${id?.let { "\"id\": $it," }.orEmpty()}
            ${attributes?.let { "\"attributes\": $it," }.orEmpty()}
            "references": {"org": {"id": "$organizationId", "attributes": {"name": "my-org"}}}
          }],
          "page": $page
        }
    """.trimIndent()
)

private fun MockWebServer.client() = CircleCIAPIClient("test-token", url("/api/").toString()).clientV3()

// Mirror the README trigger example.
private fun awaitRunVisibility(
    client: CircleCIAPIClientV3,
    runId: String,
    retryDelay: Duration,
): RunResponse {
    repeat(4) {
        try {
            return client.getRun(runId).blockingSingle()
        } catch (error: HttpException) {
            if (error.code() != 404) throw error
            Thread.sleep(retryDelay.inWholeMilliseconds)
        }
    }
    return client.getRun(runId).blockingSingle()
}

private fun awaitRunCompletion(
    client: CircleCIAPIClientV3,
    runId: String,
    firstStatus: RunResponse,
    pollInterval: Duration,
    timeout: Duration,
): RunResponse {
    val actualId: String? = firstStatus.data.id
    check(!actualId.isNullOrBlank()) { "Run $runId response must contain a non-blank ID" }
    check(actualId == runId) { "Run $runId response contained a different ID: $actualId" }
    if (firstStatus.data.attributes.phase == "ended") return firstStatus
    return client.waitForRun(runId, pollInterval, timeout)
        .delaySubscription(pollInterval.inWholeNanoseconds, NANOSECONDS)
        .blockingGet()
}

private class TriggerParameters {
    val entryReads = AtomicInteger()
    val request = TriggerRunRequest(pipelineId, parameters = object : Map<String, Any> by mapOf("deploy" to true) {
        override val entries: Set<Map.Entry<String, Any>>
            get() {
                entryReads.incrementAndGet()
                return mapOf("deploy" to true).entries
            }
    })
}

private fun withGatedTriggerServer(
    releaseSlot: CountDownLatch,
    block: (MockWebServer, CircleCIAPIClientV3) -> Unit,
) {
    val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    val transport = OkHttpClient.Builder()
        .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
        .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 })
        .build()
    MockWebServer().use { server ->
        server.useHttps(serverTls.sslSocketFactory())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v3/runs/$runId" -> {
                    releaseSlot.await(10, SECONDS)
                    run("ended", "\"succeeded\"")
                }
                "/api/v3/runs" -> MockResponse(code = 307, headers = headersOf("Location", "/redirected"))
                "/redirected" -> createdRun()
                else -> MockResponse(code = 404)
            }
        }
        server.start()
        val client = CircleCIAPIClient.async("test-token", server.url("/api/").toString(), transport).clientV3()
        block(server, client)
    }
}

private fun assertTriggerReplay(server: MockWebServer) {
    val initial = requireNotNull(server.takeRequest(5, SECONDS))
    val replay = requireNotNull(server.takeRequest(5, SECONDS))
    val body = requireNotNull(initial.body)
    val expected = """{"data":{"attributes":{"parameters":{"deploy":true}},"references":{"pipeline":{"id":"$pipelineId"}}}}"""
    assertEquals(JsonParser.parseString(expected), JsonParser.parseString(body.utf8()))
    assertEquals(body, replay.body)
    assertEquals("/api/v3/runs", initial.url.encodedPath)
    assertEquals("/redirected", replay.url.encodedPath)
    listOf(initial, replay).forEach {
        assertEquals("POST", it.method)
        assertEquals(body.size.toString(), it.headers["Content-Length"])
    }
}

private fun createdRun() = MockResponse(
    code = 201,
    body = """
    {
      "data": {
        "id": "$runId",
        "attributes": {"created_at": "2026-11-18T00:00:00Z"},
        "references": {
          "pipeline": {"id": "$pipelineId"},
          "project": {"id": "$projectId"},
          "user": {"id": "66666666-6666-4666-8666-666666666666"}
        }
      }
    }
    """.trimIndent()
)

private fun run(phase: String, outcome: String, errors: String? = null, warnings: String? = null) = MockResponse(
    body = """
        {"data":{"id":"$runId","attributes":{
            "phase":"$phase","current_outcome":$outcome,"number":2147483648,
            "created_at":"2026-11-30T00:00:00Z"${diagnosticFields(errors, warnings)}
        }}}
    """.trimIndent()
)

private const val workflowId = "77777777-7777-4777-8777-777777777777"

private const val validWorkflow = """{"id":"$workflowId"}"""

private fun workflowSummaryJson(items: String) = """
    {
      "items":[$items],
      "count_by_phase":{"ended":5,"running":1},
      "count_by_outcome":{"succeeded":4,"failed":1},
      "total_count":6,
      "is_truncated":true
    }
""".trimIndent()

private val workflowSummary = RunListResponse.WorkflowSummary(
    items = listOf(RunListResponse.Workflow(workflowId)),
    countByPhase = mapOf("ended" to 5, "running" to 1),
    countByOutcome = mapOf("succeeded" to 4, "failed" to 1),
    totalCount = 6,
    isTruncated = true
)

private fun runPage(
    vcs: String,
    page: String,
    errors: String? = null,
    warnings: String? = null,
    firstOutcome: String? = null,
    workflows: String? = null,
) = MockResponse(
    body = """
    {
      "data": [{
        "id": "$runId",
        "attributes": {"phase":"queued","current_outcome":${firstOutcome?.let { "\"$it\"" }},"created_at":"2026-11-18T00:00:00Z","number":2147483648${diagnosticFields(errors, warnings)}${workflows?.let { ""","workflows":$it""" }.orEmpty()}},
        "references": {
          "event":{"attributes":{"vcs":$vcs}},
          "project":{"id":"$projectId"},
          "pipeline":{"id":"$pipelineId","attributes":{}},
          "trigger":{"id":"44444444-4444-4444-8444-444444444444","attributes":{"event_source":{}}}
        }
      }, {
        "id": "$previousRunId",
        "attributes": {"phase":"ended","current_outcome":"succeeded","created_at":"2026-11-17T00:00:00Z","number":0},
        "references": {"event":{"attributes":{"vcs":null}},"project":{"id":"$projectId"}}
      }],
      "page": $page
    }
    """.trimIndent()
)

private fun diagnosticFields(errors: String?, warnings: String?) =
    errors?.let { ""","errors":$it""" }.orEmpty() + warnings?.let { ""","warnings":$it""" }.orEmpty()

private fun assertRequest(request: RecordedRequest, method: String, path: String) {
    assertEquals(method, request.method)
    assertEquals(path, request.target)
    assertEquals("Bearer test-token", request.headers["Authorization"])
    assertNull(request.headers["Circle-Token"])
}
