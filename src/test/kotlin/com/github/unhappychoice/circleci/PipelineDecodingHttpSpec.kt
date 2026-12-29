package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Pipeline
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object PipelineDecodingHttpSpec : Spek({
    val slug = "gh/example/project"
    val endpoints: Map<String, (CircleCIAPIClientV2) -> Observable<Pipeline>> = mapOf(
        "getProjectPipelines" to { it.getProjectPipelines(slug).map { page -> page.items.single() } },
        "getPipelineById" to { it.getPipelineById("pipeline-id") },
        "getPipelineByNumber" to { it.getPipelineByNumber(slug, 42) }
    )
    endpoints.forEach { (name, fetch) ->
        fun response(record: String) = if (name == "getProjectPipelines") """{"items":[$record]}""" else record

        invalidPipelines().forEach { (description, record) ->
            test("$name rejects $description") {
                withPipelineResponse(response(record)) { fetch(it).test().assertFailure(JsonSyntaxException::class.java) }
            }
        }

        test("$name accepts a pipeline with only required fields") {
            withPipelineResponse(response(requiredPipelineJson())) {
                val pipeline = fetch(it).blockingSingle()
                assertEquals("pipeline-id", pipeline.id)
                assertEquals(42L, pipeline.number)
                assertNull(pipeline.updatedAt)
                assertNull(pipeline.triggerParameters)
                assertNull(pipeline.vcs)
                assertNull(pipeline.warnings)
            }
        }
    }
})

internal fun requiredPipelineJson(extraFields: String = "") = """
    {
      "id":"pipeline-id",
      "errors":[],
      "project_slug":"gh/example/project",
      "number":42,
      "state":"created",
      "created_at":"2020-01-01T00:00:00Z",
      $extraFields
      "trigger":{"type":"api","received_at":"2020-01-01T00:00:00Z","actor":{"login":"example"}}
    }
""".trimIndent()

private fun invalidPipelines() = buildMap {
    put("a null record", "null")
    put("an empty object", "{}")
    val record = JsonParser.parseString(requiredPipelineJson()).asJsonObject
    record.keySet().forEach { field ->
        put("missing $field", record.deepCopy().apply { remove(field) }.toString())
        put("null $field", record.deepCopy().apply { add(field, null) }.toString())
    }
    listOf("\"\"", "\"  \"", "123", "false", "{}", "[]").forEach { id ->
        put("id $id", record.deepCopy().apply { add("id", JsonParser.parseString(id)) }.toString())
    }
}

private fun withPipelineResponse(body: String, check: (CircleCIAPIClientV2) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        check(CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2())
    }
}
