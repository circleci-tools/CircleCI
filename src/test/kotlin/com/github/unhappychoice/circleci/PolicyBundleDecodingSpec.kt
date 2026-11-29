package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Policy
import com.github.unhappychoice.circleci.v2.response.PolicyBundle
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object PolicyBundleDecodingSpec : Spek({
    test("decodes the current policy bundle") {
        assertPolicyBundle("/api/v2/owner/owner-id/context/config/policy-bundle") {
            it.getPolicyBundle("owner-id", "config").blockingFirst()
        }
    }

    test("decodes the policy bundle recorded in a decision log") {
        assertPolicyBundle("/api/v2/owner/owner-id/context/config/decision/decision-id/policy-bundle") {
            it.getDecisionLogPolicyBundle("owner-id", "config", "decision-id").blockingFirst()
        }
    }

    test("replaces a null policy in the current bundle") {
        assertPolicyBundle(
            "/api/v2/owner/owner-id/context/config/policy-bundle",
            """{"require-tests":null,"require-tests":[]}""",
            mapOf("require-tests" to emptyList())
        ) {
            it.getPolicyBundle("owner-id", "config").blockingFirst()
        }
    }

    test("replaces a null policy in a decision log bundle encoded as entries") {
        assertPolicyBundle(
            "/api/v2/owner/owner-id/context/config/decision/decision-id/policy-bundle",
            """[["require-tests",null],["require-tests",[]]]""",
            mapOf("require-tests" to emptyList())
        ) {
            it.getDecisionLogPolicyBundle("owner-id", "config", "decision-id").blockingFirst()
        }
    }

    test("rejects duplicate policy names when the first value is non-null") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"require-tests":[],"require-tests":null}"""))
            val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

            client.getPolicyBundle("owner-id", "config").test().assertFailure(JsonSyntaxException::class.java)
        }
    }
})

private fun assertPolicyBundle(
    path: String,
    body: String = bundleJson,
    expected: PolicyBundle = expectedBundle,
    read: (CircleCIAPIClientV2) -> PolicyBundle
) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(headers = headersOf("Content-Type", "application/json"), body = body))
        val client = CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()

        assertEquals(expected, read(client))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals(path, request.target)
    }
}

private val expectedBundle: PolicyBundle = mapOf(
    "require-tests" to listOf(
        Policy("require-tests", "package require_tests", "2024-01-01T00:00:00Z", "user-1"),
        Policy("require-tests", "package require_tests\nimport data.rules", "2024-01-02T00:00:00Z", "user-2")
    ),
    "require-docs" to listOf(
        Policy("require-docs", "package require_docs", "2024-01-03T00:00:00Z", "user-3")
    )
)

private val bundleJson = """
    {
        "require-tests": [
            {
                "name": "require-tests",
                "content": "package require_tests",
                "created_at": "2024-01-01T00:00:00Z",
                "created_by": "user-1"
            },
            {
                "name": "require-tests",
                "content": "package require_tests\nimport data.rules",
                "created_at": "2024-01-02T00:00:00Z",
                "created_by": "user-2"
            }
        ],
        "require-docs": [
            {
                "name": "require-docs",
                "content": "package require_docs",
                "created_at": "2024-01-03T00:00:00Z",
                "created_by": "user-3"
            }
        ]
    }
""".trimIndent()
