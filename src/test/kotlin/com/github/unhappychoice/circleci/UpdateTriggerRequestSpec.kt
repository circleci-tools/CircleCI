package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateTriggerRequest.EventSource.Schedule
import com.github.unhappychoice.circleci.v2.request.UpdateTriggerRequest
import com.github.unhappychoice.circleci.v2.request.UpdateTriggerRequest.EventSource
import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object UpdateTriggerRequestSpec : Spek({
    test("rejects unsupported event presets") {
        assertThrows(IllegalArgumentException::class.java) { UpdateTriggerRequest(eventPreset = "unknown") }
    }

    test("accepts each documented event preset without a provider") {
        listOf(
            "all-pushes", "only-tags", "default-branch-pushes", "only-build-prs", "only-open-prs",
            "only-labeled-prs", "only-merged-prs", "only-ready-for-review-prs", "only-build-pushes-to-non-draft-prs",
            "only-merged-or-closed-prs", "pr-comment-equals-run-ci", "non-draft-pr-opened", "pushes-to-merge-queues"
        ).forEach { UpdateTriggerRequest(eventPreset = it) }
    }

    test("rejects unsupported schedule actors") {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateTriggerRequest(eventSource = EventSource(schedule = Schedule(attributionActor = "unknown")))
        }
    }

    test("decoding rejects unsupported schedule actors") {
        val json = """{"event_source":{"schedule":{"attribution_actor":"unknown"}}}"""
        assertThrows(IllegalArgumentException::class.java) { Gson().fromJson(json, UpdateTriggerRequest::class.java) }
    }

    test("decoding preserves supported and omitted schedule actors") {
        listOf("current", "system", null).forEach { actor ->
            val request = UpdateTriggerRequest(eventSource = EventSource(schedule = Schedule(attributionActor = actor)))
            val gson = Gson()
            assertEquals(request, gson.fromJson(gson.toJson(request), UpdateTriggerRequest::class.java))
        }
    }

    test("allows independent updates to the schedule actor and cron expression") {
        listOf("current", "system").forEach { actor ->
            UpdateTriggerRequest(eventSource = EventSource(schedule = Schedule(attributionActor = actor)))
        }
        UpdateTriggerRequest(eventSource = EventSource(schedule = Schedule(cronExpression = "*/5 * * * *")))
    }
})
