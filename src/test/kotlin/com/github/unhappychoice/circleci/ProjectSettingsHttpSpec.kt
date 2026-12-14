package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.PatchProjectSettingsRequest
import com.google.gson.JsonParser
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

object ProjectSettingsHttpSpec : Spek({
    val settingsPath = "/api/v2/project/github/example/project/settings"

    test("getProjectSettings decodes advanced settings and leaves omitted fields unset") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"advanced":{"build_prs_only":true,"pr_only_branch_overrides":["main"]}}"""))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val response = client.getProjectSettings("github", "example", "project").blockingSingle()
            val settings = requireNotNull(response.advanced)

            val request = requireNotNull(server.takeRequest(1, SECONDS))
            assertEquals("GET", request.method)
            assertEquals(settingsPath, request.target)
            assertEquals(true, settings.buildPrsOnly)
            assertEquals(listOf("main"), settings.prOnlyBranchOverrides)
            assertNull(settings.autocancelBuilds)
        }
    }

    test("patchProjectSettings sends explicit false and empty lists while omitting unset fields") {
        MockWebServer().use { server ->
            server.start()
            val settingsJson = """{"advanced":{"build_prs_only":false,"pr_only_branch_overrides":[]}}"""
            server.enqueue(MockResponse(body = settingsJson))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val response = client.patchProjectSettings("github", "example", "project", partialSettings).blockingSingle()
            val settings = requireNotNull(response.advanced)

            val request = requireNotNull(server.takeRequest(1, SECONDS))
            assertEquals("PATCH", request.method)
            assertEquals(settingsPath, request.target)
            assertEquals(JsonParser.parseString(settingsJson), JsonParser.parseString(requireNotNull(request.body).utf8()))
            assertEquals(false, settings.buildPrsOnly)
            assertEquals(emptyList<String>(), settings.prOnlyBranchOverrides)
        }
    }

    test("getProjectSettings decodes an omitted advanced object as null") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = "{}"))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val settings = client.getProjectSettings("github", "example", "project").blockingSingle()

            assertNull(settings.advanced)
        }
    }

    test("patchProjectSettings decodes an omitted advanced object as null") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = "{}"))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            val settings = client.patchProjectSettings("github", "example", "project", partialSettings).blockingSingle()

            assertNull(settings.advanced)
        }
    }

    test("patchProjectSettings exposes the status and body when access is forbidden") {
        MockWebServer().use { server ->
            server.start()
            val body = """{"message":"Forbidden"}"""
            server.enqueue(MockResponse(code = 403, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.patchProjectSettings("github", "example", "project", partialSettings).test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 403 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})

private val partialSettings = PatchProjectSettingsRequest(
    advanced = PatchProjectSettingsRequest.AdvancedSettings(
        autocancelBuilds = null,
        buildForkPrs = null,
        buildPrsOnly = false,
        disableSsh = null,
        forksReceiveSecretEnvVars = null,
        oss = null,
        setGithubStatus = null,
        setupWorkflows = null,
        writeSettingsRequiresAdmin = null,
        prOnlyBranchOverrides = emptyList()
    )
)
