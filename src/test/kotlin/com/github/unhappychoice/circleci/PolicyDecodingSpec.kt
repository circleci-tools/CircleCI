package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Policy
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object PolicyDecodingSpec : Spek({
    listOf(
        """{"name":"example"}""" to Policy(name = "example"),
        """{"content":"package example"}""" to Policy(content = "package example"),
        """{}""" to Policy()
    ).forEach { (json, expected) ->
        test("decodes a policy document from $json") {
            assertPolicy(json, expected) {
                it.getPolicyDocument("owner-id", "config", "example").blockingFirst()
            }
        }

        val bundle = """{"example":[$json]}"""
        test("decodes a current policy bundle entry from $json") {
            assertPolicy(bundle, expected) {
                it.getPolicyBundle("owner-id", "config").blockingFirst().getValue("example").single()
            }
        }

        test("decodes a decision log policy bundle entry from $json") {
            assertPolicy(bundle, expected) {
                it.getDecisionLogPolicyBundle("owner-id", "config", "decision-id")
                    .blockingFirst().getValue("example").single()
            }
        }
    }
})

private fun assertPolicy(body: String, expected: Policy, read: (CircleCIAPIClientV2) -> Policy) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        val policy = read(CircleCIAPIClient("token", server.url("/api/").toString()).clientV2())

        assertEquals(expected.name, policy.name)
        assertEquals(expected.content, policy.content)
        assertEquals(expected, policy.copy())
    }
}
