package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateTriggerRequest
import com.github.unhappychoice.circleci.v2.request.CreateTriggerRequest.EventSource
import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object CreateTriggerRequestSpec : Spek({
    val repo = EventSource.Repo("repo-id")
    val schedule = EventSource.Schedule(attributionActor = "current")

    val gson = Gson()
    listOf(
        """{}""",
        """{"provider":"github"}""",
        """{"provider":"github_app","repo":{"external_id":" "}}""",
        """{"provider":"webhook","schedule":{}}""",
        """{"provider":"schedule"}"""
    ).forEach { source ->
        test("decoding rejects invalid event source $source alone and inside a trigger") {
            assertThrows(IllegalArgumentException::class.java) { gson.fromJson(source, EventSource::class.java) }
            assertThrows(IllegalArgumentException::class.java) {
                gson.fromJson("""{"event_source":$source}""", CreateTriggerRequest::class.java)
            }
        }
    }

    test("decoding rejects an unsupported actor even in an otherwise valid schedule trigger") {
        val settings = """{"attribution_actor":"unknown"}"""
        val source = """{"provider":"schedule","schedule":$settings}"""
        val trigger = """{"event_source":$source,"event_name":"build","checkout_ref":"main","config_ref":"main"}"""
        assertThrows(IllegalArgumentException::class.java) { gson.fromJson(settings, EventSource.Schedule::class.java) }
        assertThrows(IllegalArgumentException::class.java) { gson.fromJson(source, EventSource::class.java) }
        assertThrows(IllegalArgumentException::class.java) { gson.fromJson(trigger, CreateTriggerRequest::class.java) }
    }

    test("decoding allows supported and omitted schedule actors") {
        listOf("current", "system", null).forEach { actor ->
            val settings = EventSource.Schedule(attributionActor = actor)
            assertEquals(settings, gson.fromJson(gson.toJson(settings), EventSource.Schedule::class.java))
        }
    }

    val github = """{"provider":"github_app","repo":{"external_id":"repo-id"}}"""
    val oauth = """{"provider":"github_oauth","repo":{"external_id":"repo-id"}}"""
    listOf(
        """{}""",
        """{"event_source":null}""",
        """{"event_source":$github,"parameters":{"replicas":2}}""",
        """{"event_source":$github,"event_preset":"unknown"}""",
        """{"event_source":$oauth,"event_preset":"all-pushes","disabled":false}""",
        """{"event_source":{"provider":"webhook"},"event_name":"build","checkout_ref":"main"}"""
    ).forEach { json ->
        test("decoding rejects invalid trigger fields in $json") {
            assertThrows(IllegalArgumentException::class.java) { gson.fromJson(json, CreateTriggerRequest::class.java) }
        }
    }

    test("decoding and encoding preserves a valid GitHub trigger") {
        val json = """{"event_source":$github,"event_preset":"only-tags","disabled":false}"""
        val request = gson.fromJson(json, CreateTriggerRequest::class.java)
        assertEquals(CreateTriggerRequest(EventSource("github_app", repo), eventPreset = "only-tags", disabled = false), request)
        assertEquals(json, gson.toJson(request))
    }

    test("rejects unsupported providers and invalid schedule settings") {
        assertThrows(IllegalArgumentException::class.java) { EventSource("unknown") }
        assertThrows(IllegalArgumentException::class.java) { EventSource("schedule") }
        assertThrows(IllegalArgumentException::class.java) {
            EventSource("schedule", schedule = EventSource.Schedule(attributionActor = "unknown"))
        }
    }

    listOf(EventSource("webhook"), EventSource("schedule", schedule = schedule)).forEach { source ->
        test("${source.provider} requires a name and both refs and excludes presets and repositories") {
            val request = CreateTriggerRequest(source, eventName = "build", checkoutRef = "main", configRef = "config")
            assertThrows(IllegalArgumentException::class.java) { CreateTriggerRequest(source) }
            assertThrows(IllegalArgumentException::class.java) { request.copy(eventName = null) }
            assertThrows(IllegalArgumentException::class.java) { request.copy(eventName = " ") }
            assertThrows(IllegalArgumentException::class.java) { request.copy(checkoutRef = null) }
            assertThrows(IllegalArgumentException::class.java) { request.copy(checkoutRef = " ") }
            assertThrows(IllegalArgumentException::class.java) { request.copy(configRef = null) }
            assertThrows(IllegalArgumentException::class.java) { request.copy(configRef = " ") }
            assertThrows(IllegalArgumentException::class.java) { request.copy(eventPreset = "all-pushes") }
            assertThrows(IllegalArgumentException::class.java) { source.copy(repo = repo) }
        }
    }

    test("webhook excludes schedule settings and parameters") {
        val source = EventSource("webhook")
        val request = CreateTriggerRequest(source, eventName = "alert", checkoutRef = "main", configRef = "config")
        assertThrows(IllegalArgumentException::class.java) { source.copy(schedule = schedule) }
        assertThrows(IllegalArgumentException::class.java) { request.copy(parameters = emptyMap()) }
    }

    listOf("github_app", "github_server", "github_oauth").forEach { provider ->
        test("$provider requires a repository and excludes unrelated settings") {
            val source = EventSource(provider, repo = repo)
            val request = CreateTriggerRequest(source, eventPreset = "all-pushes")
            assertThrows(IllegalArgumentException::class.java) { EventSource(provider) }
            assertThrows(IllegalArgumentException::class.java) { source.copy(repo = EventSource.Repo(" ")) }
            assertThrows(IllegalArgumentException::class.java) { source.copy(webhook = EventSource.Webhook()) }
            assertThrows(IllegalArgumentException::class.java) { source.copy(schedule = schedule) }
            assertThrows(IllegalArgumentException::class.java) { request.copy(eventName = "build") }
            assertThrows(IllegalArgumentException::class.java) { request.copy(parameters = emptyMap()) }
            assertThrows(IllegalArgumentException::class.java) { request.copy(eventPreset = "unknown") }
        }
    }

    test("github_oauth requires an OAuth preset and excludes refs and disabled") {
        val source = EventSource("github_oauth", repo = repo)
        val request = CreateTriggerRequest(source, eventPreset = "only-build-prs")
        assertThrows(IllegalArgumentException::class.java) { CreateTriggerRequest(source) }
        assertThrows(IllegalArgumentException::class.java) { request.copy(eventPreset = "only-tags") }
        assertThrows(IllegalArgumentException::class.java) { request.copy(checkoutRef = "main") }
        assertThrows(IllegalArgumentException::class.java) { request.copy(configRef = "main") }
        assertThrows(IllegalArgumentException::class.java) { request.copy(disabled = false) }
    }

    listOf("github_app", "github_server").forEach { provider ->
        test("$provider allows optional presets and independent cross-repository refs") {
            val source = EventSource(provider, repo = repo)
            CreateTriggerRequest(source, checkoutRef = "main", disabled = true)
            CreateTriggerRequest(source, configRef = "config", eventPreset = "only-tags")
        }
    }
})
