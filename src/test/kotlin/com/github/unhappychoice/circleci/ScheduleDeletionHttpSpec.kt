package com.github.unhappychoice.circleci

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.TimeUnit.SECONDS

object ScheduleDeletionHttpSpec : Spek({
    test("deleteSchedule sends DELETE for the schedule ID and decodes the confirmation") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            server.enqueue(MockResponse(body = """{"message":"Schedule deleted."}"""))

            assertEquals("Schedule deleted.", client.deleteSchedule("schedule-id").blockingSingle().message)
            val request = requireNotNull(server.takeRequest(1, SECONDS))
            assertEquals("DELETE", request.method)
            assertEquals("/api/v2/schedule/schedule-id", request.target)
        }
    }

    test("deleteSchedule propagates the HTTP status and body for a missing schedule") {
        MockWebServer().use { server ->
            server.start()
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            val body = """{"message":"Schedule not found."}"""
            server.enqueue(MockResponse(code = 404, body = body))

            client.deleteSchedule("missing-schedule").test()
                .assertNoValues().assertNotComplete().assertError { error ->
                    error is HttpException && error.code() == 404 && error.response()?.errorBody()?.string() == body
                }
        }
    }
})
