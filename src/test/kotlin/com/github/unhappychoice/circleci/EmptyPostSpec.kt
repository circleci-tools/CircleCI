package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.ContinuePipelineRequest
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object EmptyPostSpec : Spek({
    test("cancellation and approval POSTs skip the unavailable JSON encoder") {
        MockWebServer().use { server ->
            server.start()
            var submissions = 0
            val encoder = Executor {
                submissions++
                throw RejectedExecutionException()
            }
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString(), encoder).clientV2()

            listOf(
                client.cancelJob("gh/org/repo", "123"),
                client.cancelJobByJobId("job-id"),
                client.cancelWorkflow("workflow-id"),
                client.approveJob("workflow-id", "approval-id"),
            ).forEach { call ->
                server.enqueue(MockResponse(body = """{"message":"ok"}"""))
                assertEquals("ok", call.blockingSingle().message)
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertEquals(0L, request.bodySize)
            }
            assertEquals(0, submissions)

            client.continuePipeline(ContinuePipelineRequest("key", "version: 2.1")).test()
                .assertError { it is IOException && it.message == "JSON encoder is busy" }
            assertEquals(1, submissions)
        }
    }
})
