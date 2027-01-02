package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest
import com.github.unhappychoice.circleci.v2.response.TriggerNewPipelineResponse
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object TriggerNewPipelineSpec : Spek({
    val projectSlug = "gh/unhappychoice/circleci"
    val response = TriggerNewPipelineResponse(2147483648L, "pending", "pipeline-id", "2026-01-01T00:00:00Z")
    val responseJson = """{"number":2147483648,"state":"pending","id":"pipeline-id","created_at":"2026-01-01T00:00:00Z"}"""

    fun triggerAndReadBody(trigger: (CircleCIAPIClientV2) -> Observable<TriggerNewPipelineResponse>): String =
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 201, body = responseJson))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            trigger(client).test().assertResult(response)

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals(listOf("api", "v2", "project", projectSlug, "pipeline"), request.url.pathSegments)
            requireNotNull(request.body).utf8()
        }

    fun assertInvalidResponse(body: String) {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 201, body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

            client.triggerNewPipeline(projectSlug).test().assertFailure(JsonParseException::class.java)
        }
    }

    test("retains the creation response JSON fields when serialized") {
        assertEquals(JsonParser.parseString(responseJson), Gson().toJsonTree(response))
    }

    test("serializes a null creation response as JSON null") {
        assertEquals("null", Gson().toJson(null, TriggerNewPipelineResponse::class.java))
    }

    test("rejects a null creation response") {
        assertInvalidResponse("null")
    }

    listOf("number", "state", "id", "created_at").forEach { field ->
        test("rejects a missing $field") {
            val body = JsonParser.parseString(responseJson).asJsonObject
            body.remove(field)
            assertInvalidResponse(body.toString())
        }

        test("rejects a null $field") {
            val body = JsonParser.parseString(responseJson).asJsonObject
            body.add(field, JsonNull.INSTANCE)
            assertInvalidResponse(body.toString())
        }
    }

    listOf("\"\"", "\"   \"", "42", "false", "[]", "{}").forEach { value ->
        test("rejects pipeline ID $value") {
            val body = JsonParser.parseString(responseJson).asJsonObject
            body.add("id", JsonParser.parseString(value))
            assertInvalidResponse(body.toString())
        }
    }

    test("rejects a branch and tag specified together") {
        assertThrows(IllegalArgumentException::class.java) { TriggerNewPipelineRequest(branch = "main", tag = "v1") }
    }

    test("rejects adding a tag when copying a branch request") {
        val options = TriggerNewPipelineRequest(branch = "main")
        assertThrows(IllegalArgumentException::class.java) { options.copy(tag = "v1") }
    }

    test("sends an empty JSON object when options are omitted") {
        assertEquals("{}", triggerAndReadBody { it.triggerNewPipeline(projectSlug) })
    }

    test("sends only the specified branch") {
        val options = TriggerNewPipelineRequest(branch = "main")
        val body = triggerAndReadBody { it.triggerNewPipeline(projectSlug, options) }
        assertEquals(JsonParser.parseString("""{"branch":"main"}"""), JsonParser.parseString(body))
    }

    test("sends the specified branch and parameters") {
        val options = TriggerNewPipelineRequest(branch = "main", parameters = mapOf("deploy" to true, "count" to 2))
        val body = triggerAndReadBody { it.triggerNewPipeline(projectSlug, options) }
        val expected = """{"branch":"main","parameters":{"deploy":true,"count":2}}"""
        assertEquals(JsonParser.parseString(expected), JsonParser.parseString(body))
    }

    test("sends the specified tag") {
        val options = TriggerNewPipelineRequest(tag = "v1.0.0")
        val body = triggerAndReadBody { it.triggerNewPipeline(projectSlug, options) }
        assertEquals(JsonParser.parseString("""{"tag":"v1.0.0"}"""), JsonParser.parseString(body))
    }
})
