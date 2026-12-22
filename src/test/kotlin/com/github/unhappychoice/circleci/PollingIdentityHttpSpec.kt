package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Single
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

object PollingIdentityHttpSpec : Spek({
    mapOf(
        "omitted" to "",
        "null" to """"id":null,""",
        "empty" to """"id":"",""",
        "whitespace-only" to """"id":"   ",""",
        "mismatched" to """"id":"other","""
    ).forEach { (name, idField) ->
        val reason = if (name == "mismatched") "contained a different ID: other" else "must contain a non-blank ID"

        test("waitForRun rejects a successful run whose ID is $name after one request") {
            val body = """{"data":{$idField"attributes":{"phase":"ended","current_outcome":"succeeded"}}}"""
            assertRejected(body, "Run run-id response $reason") {
                it.clientV3().waitForRun("run-id", 10.milliseconds, 5.seconds)
            }
        }

        test("waitForWorkflow rejects a successful workflow whose ID is $name after one request") {
            assertRejected("""{$idField"status":"success"}""", "Workflow workflow-id response $reason") {
                it.clientV2().waitForWorkflow("workflow-id", 10.milliseconds, 5.seconds)
            }
        }
    }

    test("waitForRun reports a missing ID when the response omits data") {
        assertRejected("{}", "Run run-id response must contain a non-blank ID") {
            it.clientV3().waitForRun("run-id", 10.milliseconds, 5.seconds)
        }
    }

    test("waitForRun rejects a nonterminal snapshot for another run before polling again") {
        val body = """{"data":{"id":"other","attributes":{"phase":"running"}}}"""
        assertRejected(body, "Run run-id response contained a different ID: other") {
            it.clientV3().waitForRun("run-id", 10.milliseconds, 5.seconds)
        }
    }

    test("waitForWorkflow rejects a nonterminal snapshot for another workflow before polling again") {
        val body = """{"id":"other","status":"running"}"""
        assertRejected(body, "Workflow workflow-id response contained a different ID: other") {
            it.clientV2().waitForWorkflow("workflow-id", 10.milliseconds, 5.seconds)
        }
    }
})

private fun assertRejected(body: String, message: String, wait: (CircleCIAPIClient) -> Single<*>) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        server.enqueue(MockResponse(code = 500))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString())
        wait(client).test().awaitDone(10, SECONDS).assertNoValues().assertError {
            it is IllegalStateException && it.message == message
        }
        assertEquals(1, server.requestCount)
    }
}
