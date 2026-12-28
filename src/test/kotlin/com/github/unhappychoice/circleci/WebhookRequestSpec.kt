package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.UpdateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.WebhookScopeRequest
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object WebhookRequestSpec : Spek({
    val gson = Gson()

    fun createRequest(events: List<String>) = CreateWebhookRequest(
        name = "webhook",
        url = "https://example.com/webhook",
        signingSecret = "secret",
        scope = WebhookScopeRequest("project", "project-id"),
        events = events
    )

    listOf(
        listOf("workflow-completed"),
        listOf("job-completed"),
        listOf("job-completed", "workflow-completed")
    ).forEach { events ->
        test("create and update preserve $events") {
            assertEquals(events, createRequest(events).events)
            assertEquals(events, UpdateWebhookRequest(events = events).events)
        }
    }

    listOf(
        listOf("job-completed", "job-completed"),
        listOf("build-completed"),
        listOf("workflow-completed", "build-completed")
    ).forEach { events ->
        test("create and update reject $events during construction") {
            assertThrows(IllegalArgumentException::class.java) { createRequest(events) }
            assertThrows(IllegalArgumentException::class.java) { UpdateWebhookRequest(events = events) }
        }
    }

    listOf("name", "url", "signing-secret", "scope", "events").forEach { field ->
        test("decoding a webhook requires $field") {
            val json = gson.toJsonTree(createRequest(listOf("workflow-completed"))).asJsonObject
            json.remove(field)
            assertThrows(IllegalArgumentException::class.java) {
                gson.fromJson(json, CreateWebhookRequest::class.java)
            }
        }
    }

    test("decoding a null verify-tls keeps the constructor default") {
        val request = createRequest(listOf("workflow-completed"))
        val json = gson.toJsonTree(request).asJsonObject
        json.add("verify-tls", null)
        assertEquals(request, gson.fromJson(json, CreateWebhookRequest::class.java))
    }

    test("create and update reject invalid destinations without exposing credentials") {
        val create = createRequest(listOf("workflow-completed"))
        listOf(
            "", "example.com/hook", "//example.com/hook", "http://example.com/secret",
            "https:hook", "https:///hook", "https://bad host/secret",
            "https://example.com:0/hook", "https://example.com:65536/hook"
        ).forEach { url ->
            val createError = assertThrows(IllegalArgumentException::class.java) {
                create.copy(url = url, verifyTls = false)
            }
            val updateError = assertThrows(IllegalArgumentException::class.java) {
                UpdateWebhookRequest(url = url, verifyTls = false)
            }
            listOf(createError, updateError).forEach { error ->
                assertEquals("Webhook URL must be a valid HTTPS URL.", error.message)
                assertNull(error.cause)
            }
        }
    }

    test("create and update preserve HTTPS destinations when TLS verification is disabled") {
        val url = "https://Example.com:8443/hooks/a%2Fb?token=secret"
        val create = createRequest(listOf("workflow-completed")).copy(url = url, verifyTls = false)
        val update = UpdateWebhookRequest(url = url, verifyTls = false)
        listOf(create, update).forEach { request ->
            val json = gson.toJsonTree(request).asJsonObject
            assertEquals(url, json["url"].asString)
            assertEquals(false, json["verify-tls"].asBoolean)
        }
    }

    test("create sends all required webhook fields") {
        val request = createRequest(listOf("workflow-completed"))
        val expected = JsonParser.parseString(
            """
            {
                "name": "webhook",
                "url": "https://example.com/webhook",
                "signing-secret": "secret",
                "scope": {"type": "project", "id": "project-id"},
                "events": ["workflow-completed"],
                "verify-tls": true
            }
            """.trimIndent()
        )
        assertEquals(expected, gson.toJsonTree(request))
        expected.asJsonObject.addProperty("verify-tls", false)
        assertEquals(expected, gson.toJsonTree(request.copy(verifyTls = false)))
    }

    test("update sends the signing secret by itself") {
        val request = UpdateWebhookRequest(signingSecret = "new-secret")
        assertEquals(JsonParser.parseString("""{"signing-secret":"new-secret"}"""), gson.toJsonTree(request))
    }

    test("update sends the TLS setting by itself, including false") {
        val request = UpdateWebhookRequest(verifyTls = false)
        assertEquals(JsonParser.parseString("""{"verify-tls":false}"""), gson.toJsonTree(request))
        assertEquals(JsonParser.parseString("""{"verify-tls":true}"""), gson.toJsonTree(request.copy(verifyTls = true)))
    }
})
