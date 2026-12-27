package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.CreateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.CreateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.RerunWorkflowRequest
import com.github.unhappychoice.circleci.v2.request.ScheduleAttributionActor
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleParameters
import com.github.unhappychoice.circleci.v2.request.UpdateScheduleTimetable
import com.github.unhappychoice.circleci.v2.request.UpdateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.WebhookScopeRequest
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object MutableRequestCollectionsHttpSpec : Spek({
    val timetable = CreateScheduleTimetable(1, listOf(8), daysOfWeek = listOf("MON"))
    val actor = ScheduleAttributionActor.SYSTEM
    val calls = mapOf<String, (CircleCIAPIClientV2) -> Observable<*>>(
        "createSchedule without a branch" to { client ->
            val parameters = mutableMapOf<String, Any>("branch" to "main")
            val request = CreateScheduleParameters("Daily", timetable, actor, parameters)
            parameters.clear()
            client.createSchedule("project", request)
        },
        "updateSchedule without a tag while clearing the description" to { client ->
            val parameters = mutableMapOf<String, Any>("tag" to "v1")
            val request = UpdateScheduleParameters(parameters = parameters, clearDescription = true)
            parameters.clear()
            client.updateSchedule("schedule", request)
        },
        "createSchedule with an invalid weekday" to { client ->
            val days = mutableListOf("MON")
            val request = CreateScheduleParameters("Daily", timetable.copy(daysOfWeek = days), actor, mapOf("branch" to "main"))
            days.add("Monday")
            client.createSchedule("project", request)
        },
        "updateSchedule with an invalid hour" to { client ->
            val hours = mutableListOf(8)
            val request = UpdateScheduleParameters(timetable = UpdateScheduleTimetable(hoursOfDay = hours))
            hours.add(25)
            client.updateSchedule("schedule", request)
        },
        "createWebhook with an unknown event" to { client ->
            val events = mutableListOf("job-completed")
            val request = CreateWebhookRequest("Hook", "https://example.com", "secret", WebhookScopeRequest("project", "id"), events)
            events.add("unknown")
            client.createWebhook(request)
        },
        "updateWebhook with a duplicate event" to { client ->
            val events = mutableListOf("job-completed")
            val request = UpdateWebhookRequest(events = events)
            events.add("job-completed")
            client.updateWebhook("hook", request)
        },
        "rerun with a job ID replaced by an empty string" to { client ->
            val jobs = mutableListOf("job")
            val request = RerunWorkflowRequest(jobs = jobs)
            jobs[0] = ""
            client.rerunWorkflow("workflow", request)
        },
        "SSH rerun without jobs" to { client ->
            val jobs = mutableListOf("job")
            val request = RerunWorkflowRequest(jobs = jobs, enableSsh = true)
            jobs.clear()
            client.rerunWorkflow("workflow", request)
        },
        "sparse rerun without jobs" to { client ->
            val jobs = mutableListOf("job")
            val request = RerunWorkflowRequest(jobs = jobs, sparseTree = true)
            jobs.clear()
            client.rerunWorkflow("workflow", request)
        }
    )

    listOf(false, true).forEach { async ->
        calls.forEach { (scenario, call) ->
            test("rejects $scenario before sending (async=$async)") {
                MockWebServer().use { server ->
                    server.start()
                    server.enqueue(MockResponse(code = 400))
                    val url = server.url("/api/").toString()
                    val api = if (async) CircleCIAPIClient.async("token", url) else CircleCIAPIClient("token", url)

                    call(api.clientV2()).test().awaitDone(5, SECONDS)
                        .assertError { it is IllegalArgumentException || it.cause is IllegalArgumentException }
                        .assertNoValues().assertNotComplete()
                    assertEquals(0, server.requestCount)
                }
            }
        }
    }
})
