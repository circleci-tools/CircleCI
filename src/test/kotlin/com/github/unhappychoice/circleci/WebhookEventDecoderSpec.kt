package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.UpdateWebhookRequest
import com.github.unhappychoice.circleci.v2.request.WebhookScopeRequest
import com.google.gson.JsonParseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object WebhookEventDecoderSpec : Spek({
    WebhookCompletionKind.entries.forEach { kind ->
        val (type, subtype) = when (kind) {
            WebhookCompletionKind.WORKFLOW -> "workflow-completed" to WebhookEvent.WorkflowCompleted::class
            WebhookCompletionKind.JOB -> "job-completed" to WebhookEvent.JobCompleted::class
        }
        test("accepts $type subscriptions and decodes the corresponding completion") {
            val events = listOf(type)
            val create = CreateWebhookRequest(
                "webhook", "https://example.com/webhook", "secret", WebhookScopeRequest("project", "project-id"), events
            )
            assertEquals(type, kind.wireName)
            assertEquals(events, create.events)
            assertEquals(events, UpdateWebhookRequest(events = events).events)

            val event = requireNotNull(decodeWebhookEvent(payload(type, """"vcs":{}""")))
            assertEquals(subtype, event::class)
            assertEquals(type, event.type)
        }
    }

    providerPayloads.forEach { (provider, metadata) ->
        test("decodes a workflow completion for $provider") {
            val event = decodeWebhookEvent(payload("workflow-completed", metadata)) as WebhookEvent.WorkflowCompleted
            assertEquals("delivery-id", event.id)
            assertEquals("workflow-completed", event.type)
            assertEquals("2022-05-27T16:20:13.954328Z", event.happenedAt)
            assertEquals(WebhookResource("webhook-id", "Notifications"), event.webhook)
            assertEquals(WebhookProject("project-id", "project", "circleci/org/project"), event.project)
            assertEquals(WebhookResource("org-id", "organization"), event.organization)
            assertEquals("workflow-id", event.workflow.id)
            assertEquals("failed", event.workflow.status)
            assertEquals("2022-05-27T16:20:13Z", event.workflow.stoppedAt)
            assertEquals("pipeline-id", event.pipeline.id)
            assertEquals(130L, event.pipeline.number)
            assertEquals("webhook", event.pipeline.triggerType)
            assertEquals(if (provider == "OAuth") "github" else null, event.pipeline.vcs?.get("provider_name"))
            val trigger = event.pipeline.triggerParameters?.get("circleci") as? Map<*, *>
            assertEquals(if (provider == "OAuth") null else "gitlab", trigger?.get("trigger_type"))
        }

        test("decodes a job completion for $provider") {
            val body = payload("job-completed", metadata, includeWorkflow = provider == "OAuth")
            val event = decodeWebhookEvent(body) as WebhookEvent.JobCompleted
            assertEquals("delivery-id", event.id)
            assertEquals("job-completed", event.type)
            assertEquals("pipeline-id", event.pipeline.id)
            assertEquals(if (provider == "OAuth") "workflow-id" else null, event.workflow?.id)
            assertNull(event.workflow?.status)
            assertNull(event.workflow?.stoppedAt)
            assertEquals(
                WebhookJob("job-id", 136, "test", "success", "2022-05-27T16:20:10Z", null),
                event.job
            )
        }
    }

    listOf("workflow-completed", "job-completed").forEach { type ->
        test("redacts trigger parameters from $type strings") {
            val secret = "synthetic-trigger-secret"
            val body = payload(type, """"trigger_parameters":{"credential":"$secret"}""")
            val event = decodeWebhookEvent(body) as WebhookEvent.Completion

            assertEquals(secret, event.pipeline.triggerParameters?.get("credential"))
            assertFalse(event.pipeline.toString().contains(secret))
            assertFalse(event.toString().contains(secret))
        }
    }

    listOf("workflow-completed", "job-completed", "future-event").forEach { type ->
        test("skips 100,000 ignored objects before a late $type discriminator") {
            val original = payload(type, """"vcs":{"branch":"main"}""")
            val ignored = """{"n":1},""".repeat(99_999) + """{"n":1}"""
            val reordered = original.decodeToString()
                .replace(""""type":"$type",""", "")
                .replace(""""future_field":[]""", """"future_field":[$ignored],"type":"$type"""")
            assertEquals(decodeWebhookEvent(original), decodeWebhookEvent(reordered.toByteArray()))
        }

        test("rejects malformed ignored fields for $type") {
            val body = payload(type, """"vcs":{}""").decodeToString()
            listOf("[1,]", """{"key":}""", """"bad\q"""", "\"raw\nline\"", """{"bad${'\t'}key":0}""").forEach {
                assertNull(decodeWebhookEvent(body.replace("[]", it).toByteArray()), it)
            }
            val invalid = body.replace("[]", "\"marker\"").toByteArray()
            invalid[invalid.lastIndexOf('m'.code.toByte())] = 0xff.toByte()
            assertNull(decodeWebhookEvent(invalid))
        }
    }

    test("skips completion fields with unrelated shapes before an unknown type") {
        val body = """{"pipeline":{"vcs":[1]},"workflow":false,"type":"future","id":"delivery-id"}"""
        assertEquals(WebhookEvent.Unknown("delivery-id", "future"), decodeWebhookEvent(body.toByteArray()))
    }

    test("preserves exact numbers and nested metadata") {
        val decimal = "9007199254740993.1234567890123456789"
        val metadata = """"vcs":{"values":[$decimal,null,true]},"trigger_parameters":{"n":$decimal}"""
        val body = payload("job-completed", metadata).decodeToString()
            .replace("\"number\":130", "\"number\":${Long.MAX_VALUE}")
        val event = decodeWebhookEvent(body.toByteArray()) as WebhookEvent.JobCompleted
        assertEquals(Long.MAX_VALUE, event.pipeline.number)
        assertEquals(listOf(decimal.toBigDecimal(), null, true), event.pipeline.vcs?.get("values"))
        assertEquals(decimal.toBigDecimal(), event.pipeline.triggerParameters?.get("n"))
    }

    test("retains the signed envelope for unfamiliar event types") {
        val body = """{"id":"delivery-id","type":"pipeline-completed","project":42}"""
        assertEquals(WebhookEvent.Unknown("delivery-id", "pipeline-completed"), decodeWebhookEvent(body.toByteArray()))
    }

    test("accepts absent or null provider metadata and preserves unfamiliar statuses") {
        val body = payload("workflow-completed", """"vcs":null""").decodeToString()
            .replace("\"failed\"", "\"new-status\"")
        val event = decodeWebhookEvent(body.toByteArray()) as WebhookEvent.WorkflowCompleted
        assertNull(event.pipeline.vcs)
        assertNull(event.pipeline.triggerParameters)
        assertEquals("new-status", event.workflow.status)
    }

    test("rejects a webhook reader that leaves object fields unread") {
        assertThrows(JsonParseException::class.java) {
            """{"id":"delivery-id"}""".toByteArray().readWebhook { beginObject() }
        }
    }

    test("rejects invalid JSON and invalid envelopes") {
        listOf(
            "", "{", "[]", "null", """{"id":"  ","type":"new"}""", """{"id":42,"type":"new"}""",
            """{"id":"delivery-id","type":false}""", """{"id":"delivery-id"}""",
            """{"type":"new"}""", """{"id":"delivery-id","type":"new",}""",
            """{"id":"delivery-id","type":"new"} {}"""
        ).forEach { assertNull(decodeWebhookEvent(it.toByteArray()), it) }
        assertNull(decodeWebhookEvent(byteArrayOf(0xc3.toByte(), 0x28)))
    }

    listOf("webhook", "project", "organization", "pipeline", "trigger", "job").forEach { field ->
        test("rejects a job completion without $field") {
            val body = payload("job-completed", """"vcs":{}""").decodeToString()
            val missing = body.replace("\"$field\":", "\"ignored\":")
            assertNull(decodeWebhookEvent(missing.toByteArray()))
        }
    }

    test("rejects a job without its own number") {
        val body = payload("job-completed", """"vcs":{}""").decodeToString()
        assertNull(decodeWebhookEvent(body.replace("\"number\":136,", "").toByteArray()))
    }

    test("accepts a null workflow and skips unknown job and pipeline fields") {
        val body = payload("job-completed", """"vcs":{}""", includeWorkflow = false)
        val extended = body.decodeToString()
            .replace("\"job\":{", """"workflow":null,"job":{"extra":[1],""")
            .replace("\"pipeline\":{", """"pipeline":{"extra":{"nested":true},""")
        assertEquals(decodeWebhookEvent(body), decodeWebhookEvent(extended.toByteArray()))
    }

    test("ignores an unrelated job field on workflow completions") {
        val body = payload("workflow-completed", """"vcs":{}""")
        val extended = body.decodeToString().replace("\"future_field\":[]", "\"job\":[]")
        assertEquals(decodeWebhookEvent(body), decodeWebhookEvent(extended.toByteArray()))
    }

    test("rejects missing or incorrectly typed completion fields") {
        val body = payload("workflow-completed", """"vcs":{}""").decodeToString()
        listOf(
            body.replace("\"status\":\"failed\",", ""), body.replace("\"failed\"", "false"),
            body.replace("\"failed\"", "{}"),
            body.replace("\"number\":130,", ""),
            body.replace("\"number\":130", "\"number\":null"),
            body.replace("\"number\":130", "\"number\":\"130\""),
            body.replace("\"number\":130", "\"number\":130.5"),
            body.replace("\"vcs\":{}", "\"vcs\":[]")
        ).forEach { assertNull(decodeWebhookEvent(it.toByteArray()), it) }
        assertNull(decodeWebhookEvent(payload("workflow-completed", """"vcs":{}""", includeWorkflow = false)))
        assertNull(decodeWebhookEvent("""{"id":"delivery-id","type":"job-completed"}""".toByteArray()))
    }
})

private val providerPayloads = mapOf(
    "OAuth" to """"vcs":{"provider_name":"github","revision":"abc","branch":"main"}""",
    "GitLab or GitHub App" to """"trigger_parameters":{"circleci":{"trigger_type":"gitlab"},"git":{"branch":"main"}}"""
)

private fun payload(type: String, metadata: String, includeWorkflow: Boolean = true): ByteArray {
    val workflowStatus = if (type == "workflow-completed") {
        """"status":"failed","stopped_at":"2022-05-27T16:20:13Z""""
    } else {
        """"stopped_at":null"""
    }
    val workflow = if (includeWorkflow) {
        """"workflow":{"id":"workflow-id","name":"build","created_at":"2022-05-27T16:20:07Z",
                      "url":"https://app.circleci.com/workflows/workflow-id",$workflowStatus},"""
    } else {
        ""
    }
    val job = if (type == "job-completed") {
        """"job":{"id":"job-id","number":136,"name":"test",
                  "status":"success","started_at":"2022-05-27T16:20:10Z"},"""
    } else {
        ""
    }
    return """
        {"id":"delivery-id","type":"$type","happened_at":"2022-05-27T16:20:13.954328Z",
         "webhook":{"id":"webhook-id","name":"Notifications"},
         "project":{"id":"project-id","name":"project","slug":"circleci/org/project","future_field":true},
         "organization":{"id":"org-id","name":"organization"},
         "pipeline":{"id":"pipeline-id","number":130,"created_at":"2022-05-27T16:20:00Z",
                     "trigger":{"type":"webhook"},$metadata},
         $workflow
         $job
         "future_field":[]}
    """.trimIndent().toByteArray()
}
