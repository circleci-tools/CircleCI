package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.DeployEnvironment
import com.github.unhappychoice.circleci.v2.response.DeployEnvironmentLabel
import com.github.unhappychoice.circleci.v2.response.DeployEnvironmentListResponse
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object DeployEnvironmentHttpSpec : Spek({
    val environmentId = "123e4127-e89b-12d3-a456-426123417400"
    val environment = DeployEnvironment(
        id = environmentId,
        name = "production",
        createdAt = "2026-01-01T00:00:00Z",
        updatedAt = "2026-01-02T00:00:00Z",
        description = "Production deployment targets",
        labels = listOf(DeployEnvironmentLabel("env", "prod"), DeployEnvironmentLabel("region", "us-east-1"))
    )
    val environmentFields = """
        "id": "$environmentId",
        "name": "production",
        "created_at": "2026-01-01T00:00:00Z",
        "updated_at": "2026-01-02T00:00:00Z",
        "description": "Production deployment targets",
        "labels": [{"key": "env", "value": "prod"}, {"key": "region", "value": "us-east-1"}]
    """.trimIndent()
    val environmentJson = "{$environmentFields}"

    test("listEnvironments returns an empty list when items are omitted") {
        withEnvironmentResponse("{}") { client ->
            client.listEnvironments("org-id", 25).test().assertResult(DeployEnvironmentListResponse(emptyList(), null))
        }
    }

    test("getEnvironment preserves omitted fields when copying a partial response") {
        withEnvironmentResponse("""{"name":"production"}""") { client ->
            val partial = client.getEnvironment(environmentId).blockingSingle()
            assertEquals(DeployEnvironment(name = "production"), partial.copy())
        }
        withEnvironmentResponse("{}") { client ->
            assertEquals(DeployEnvironment(), client.getEnvironment(environmentId).blockingSingle().copy())
        }
    }

    test("listEnvironments decodes descriptions and labels without an organization ID") {
        withEnvironmentResponse("""{"items":[$environmentJson],"next_page_token":"next"}""") { client ->
            client.listEnvironments("b9291e0d-a11e-41fb-8517-c545388b5953", 25).test()
                .assertResult(DeployEnvironmentListResponse(listOf(environment), "next"))
        }
    }

    test("getEnvironment decodes all fields including the organization ID") {
        val body = """{$environmentFields,"organization_id":"org-id"}"""
        withEnvironmentResponse(body) { client ->
            client.getEnvironment(environmentId).test().assertResult(environment.copy(organizationId = "org-id"))
        }
    }

    test("getEnvironment decodes the description and labels without an organization ID") {
        withEnvironmentResponse(environmentJson) { client ->
            client.getEnvironment(environmentId).test().assertResult(environment)
        }
    }
})

private fun withEnvironmentResponse(body: String, verify: (CircleCIAPIClientV2) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(headers = headersOf("Content-Type", "application/json"), body = body))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
        verify(client)
    }
}
