package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Pipeline
import com.github.unhappychoice.circleci.v2.response.PipelineListResponse
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object PipelineListHttpSpec : Spek({
    val slug = "gh/example/project"
    val listings: Map<String, (CircleCIAPIClientV2) -> Observable<PipelineListResponse>> = mapOf(
        "listPipelines" to { it.listPipelines() },
        "getProjectPipelines" to { it.getProjectPipelines(slug) },
        "getMyProjectPipelines" to { it.getMyProjectPipelines(slug) }
    )

    test("serializes the pipeline list and continuation token with their API field names") {
        val page = PipelineListResponse(emptyList(), "next")
        val expected = JsonParser.parseString("""{"items":[],"next_page_token":"next"}""")
        assertEquals(expected, Gson().toJsonTree(page))
    }

    test("rejects a null item returned by a custom pipeline deserializer") {
        val gson = GsonBuilder()
            .registerTypeAdapter(Pipeline::class.java, JsonDeserializer<Pipeline> { _, _, _ -> null })
            .create()

        assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("""{"items":[{}]}""", PipelineListResponse::class.java)
        }
    }

    listings.forEach { (name, list) ->
        listOf(
            "null",
            "{}",
            """{"items":null}""",
            """{"items":{}}""",
            """{"items":[null]}""",
            """{"items":[42]}""",
            """{"items":[],"next_page_token":false}""",
            """{"items":[],"next_page_token":123}"""
        ).forEach { body ->
            test("$name rejects $body") {
                withPage(body) { list(it).test().assertFailure(JsonSyntaxException::class.java) }
            }
        }

        test("$name accepts an empty last page without a token") {
            withPage("""{"items":[]}""") {
                list(it).test().assertResult(PipelineListResponse(emptyList(), null))
            }
        }
    }
})

private fun withPage(body: String, check: (CircleCIAPIClientV2) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        check(CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2())
    }
}
