package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateProjectRequest
import com.github.unhappychoice.circleci.v2.request.TriggerPipelineRunRequest
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.UpdateTriggerRequest
import com.github.unhappychoice.circleci.v2.request.UpdateWebhookRequest
import com.github.unhappychoice.circleci.v2.response.Project
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object V2RequestBodiesHttpSpec : Spek({
    test("triggerPipelineRun sends a pipeline definition and omits unspecified fields") {
        val definitionId = "2338d0ae-5541-4bbf-88a2-55e9f7281f80"
        assertRequest(
            "POST", "/api/v2/project/gh/example/project/pipeline/run", """{"definition_id":"$definitionId"}""",
            response = MockResponse(code = 201, body = """{"id":"pipeline-id"}""")
        ) { it.triggerPipelineRun("gh", "example", "project", TriggerPipelineRunRequest(definitionId = definitionId)) }
    }

    test("createProject posts to the organization and returns project data") {
        assertRequest(
            "POST", "/api/v2/organization/gh%2Fexample/project", """{"name":"project"}""",
            response = MockResponse(body = projectResponse)
        ) { client ->
            client.createProject("gh/example", CreateProjectRequest("project")).doOnNext { assertEquals(expectedProject, it) }
        }
    }

    @Suppress("DEPRECATION")
    test("createProject with matching legacy names uses the organization route") {
        assertRequest(
            "POST", "/api/v2/organization/gh%2Fexample/project", """{"name":"project"}""",
            response = MockResponse(body = projectResponse)
        ) { client ->
            client.createProject("gh", "example", "project", CreateProjectRequest("project"))
                .doOnNext { assertEquals(expectedProject, it) }
        }
    }

    @Suppress("DEPRECATION")
    test("createProject with conflicting legacy names throws synchronously without sending a request") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = projectResponse))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val error = assertThrows(IllegalArgumentException::class.java) {
                client.createProject("gh", "example", "expected-project", CreateProjectRequest("other-project"))
            }

            assertEquals("project must match request.name", error.message)
            assertEquals(0, server.requestCount)
        }
    }

    test("createProject rejects a legacy settings response") {
        assertInvalidProjectResponse(legacySettingsResponse) {
            it.createProject("org-id", CreateProjectRequest("project"))
        }
    }

    test("getProjectBySlug returns complete project data") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = projectResponse))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.getProjectBySlug("gh/example/project").test().assertResult(expectedProject)
        }
    }

    val projectCalls: Map<String, (CircleCIAPIClientV2) -> Observable<Project>> = mapOf(
        "createProject" to { it.createProject("org-id", CreateProjectRequest("project")) },
        "getProjectBySlug" to { it.getProjectBySlug("gh/example/project") }
    )
    projectCalls.forEach { (endpoint, call) ->
        listOf("id", "slug", "name", "organization_name", "organization_slug", "organization_id", "vcs_info")
            .forEach { field ->
                test("$endpoint rejects project data without $field") {
                    val response = JsonParser.parseString(projectResponse).asJsonObject
                    response.remove(field)

                    assertInvalidProjectResponse(response.toString(), call)
                }
            }

        listOf("vcs_url", "provider", "default_branch").forEach { field ->
            test("$endpoint rejects project data with a null vcs_info.$field") {
                val response = JsonParser.parseString(projectResponse).asJsonObject
                response.getAsJsonObject("vcs_info").add(field, JsonNull.INSTANCE)

                assertInvalidProjectResponse(response.toString(), call)
            }
        }
    }

    test("Project serializes with the API response field names") {
        val gson = Gson()
        val project = gson.fromJson(projectResponse, Project::class.java)

        assertEquals(JsonParser.parseString(projectResponse), gson.toJsonTree(project))
    }

    test("createProjectLegacy returns settings from the project-scoped route") {
        assertRequest(
            "POST", "/api/v2/project/gh/example/project", """{"name":"project"}""",
            response = MockResponse(code = 201, body = legacySettingsResponse)
        ) { client ->
            client.createProjectLegacy("gh", "example", "project", CreateProjectRequest("project"))
                .doOnNext { assertEquals(true, it.advanced?.autocancelBuilds) }
        }
    }

    test("updateSchedule sends an empty JSON object when all fields are omitted") {
        assertRequest("PATCH", "/api/v2/schedule/schedule-id", "{}") {
            it.updateSchedule("schedule-id", UpdateScheduleParameters())
        }
    }

    test("updateSchedule sends an explicit null to clear the description") {
        assertRequest("PATCH", "/api/v2/schedule/schedule-id", """{"description":null}""") {
            it.updateSchedule("schedule-id", UpdateScheduleParameters(clearDescription = true))
        }
    }

    test("updateSchedule sends the supplied description") {
        assertRequest("PATCH", "/api/v2/schedule/schedule-id", """{"description":"Nightly build"}""") {
            it.updateSchedule("schedule-id", UpdateScheduleParameters(description = "Nightly build"))
        }
    }

    test("updateSchedule sends the supplied description when clearing is also requested") {
        val params = UpdateScheduleParameters(description = "Nightly build", clearDescription = true)
        assertRequest("PATCH", "/api/v2/schedule/schedule-id", """{"description":"Nightly build"}""") {
            it.updateSchedule("schedule-id", params)
        }
    }

    test("updateSchedule clears the description alongside a partial timetable update") {
        val params = UpdateScheduleParameters(
            timetable = UpdateScheduleTimetable(hoursOfDay = listOf(8)),
            clearDescription = true
        )
        assertRequest("PATCH", "/api/v2/schedule/schedule-id", """{"description":null,"timetable":{"hours-of-day":[8]}}""") {
            it.updateSchedule("schedule-id", params)
        }
    }

    test("UpdateTriggerRequest preserves explicit null parameters on a JSON round trip") {
        val gson = Gson()
        val json = """{"parameters":{"optional":null,"deploy":true}}"""
        val request = gson.fromJson(json, UpdateTriggerRequest::class.java)

        assertEquals(mapOf("optional" to null, "deploy" to true), request.parameters)
        assertEquals(JsonParser.parseString(json), gson.toJsonTree(request))
    }

    test("updateTrigger preserves numbers and explicit nulls in a decoded request") {
        val json = """{"parameters":{"replicas":2,"marker":9007199254740993,"threshold":0.1234567890123456789,"optional":null}}"""
        val request = Gson().fromJson(json, UpdateTriggerRequest::class.java)

        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"id":"trigger-id"}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.updateTrigger("project-id", "trigger-id", request).blockingSingle()

            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            assertEquals(json, requireNotNull(patch.body).utf8())
        }
    }

    test("updateWebhook sends the supplied fields and omits unspecified fields") {
        assertRequest("PUT", "/api/v2/webhook/webhook-id", """{"name":"Build events","verify-tls":false}""", MockResponse(body = webhookResponse())) {
            it.updateWebhook("webhook-id", UpdateWebhookRequest(name = "Build events", verifyTls = false))
        }
    }

    test("updateWebhook sends an empty JSON object when all fields are omitted") {
        assertRequest("PUT", "/api/v2/webhook/webhook-id", "{}", MockResponse(body = webhookResponse())) {
            it.updateWebhook("webhook-id", UpdateWebhookRequest())
        }
    }
})

private val expectedProject = Project(
    "gh/example/project", "project", "project-id", "example", "gh/example", "org-id",
    Project.VcsInfo("https://github.com/example/project", "GitHub", "main")
)

private val projectResponse = """
    {
        "id": "project-id",
        "name": "project",
        "slug": "gh/example/project",
        "organization_name": "example",
        "organization_slug": "gh/example",
        "organization_id": "org-id",
        "vcs_info": {
            "vcs_url": "https://github.com/example/project",
            "provider": "GitHub",
            "default_branch": "main"
        }
    }
""".trimIndent()

private const val legacySettingsResponse = """{"advanced":{"autocancel_builds":true}}"""

private fun assertInvalidProjectResponse(body: String, call: (CircleCIAPIClientV2) -> Observable<Project>) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

        call(client).test()
            .assertError(JsonParseException::class.java).assertNoValues().assertNotComplete()
    }
}

private fun assertRequest(
    method: String,
    path: String,
    expectedBody: String,
    response: MockResponse = MockResponse(body = """{"id":"example-id"}"""),
    call: (CircleCIAPIClientV2) -> Observable<*>
) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(response)
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
        call(client).test().assertComplete().assertNoErrors().assertValueCount(1)

        val request = server.takeRequest()
        assertEquals(method, request.method)
        assertEquals(path, request.url.encodedPath)
        assertEquals(JsonParser.parseString(expectedBody), JsonParser.parseString(requireNotNull(request.body).utf8()))
    }
}
