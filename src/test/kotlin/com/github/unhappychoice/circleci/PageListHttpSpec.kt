package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.PipelineListResponse
import com.github.unhappychoice.circleci.v2.response.WorkflowListResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import org.spekframework.spek2.dsl.GroupBody

object PageListHttpSpec : Spek({
    val slug = "gh/example/project"
    val pipelinePage = { token: String? -> PipelineListResponse(emptyList(), token) }
    checkPages("listPipelines", pipelinePage) { it.listPipelines() }
    checkPages("getProjectPipelines", pipelinePage) { it.getProjectPipelines(slug) }
    checkPages("getMyProjectPipelines", pipelinePage) { it.getMyProjectPipelines(slug) }
    checkPages("getPipelineWorkflows", { WorkflowListResponse(emptyList(), it) }) {
        it.getPipelineWorkflows("pipeline-id")
    }

    test("serializes the pipeline list and continuation token with their API field names") {
        val page = PipelineListResponse(emptyList(), "next")
        val expected = JsonParser.parseString("""{"items":[],"next_page_token":"next"}""")
        assertEquals(expected, Gson().toJsonTree(page))
    }
})

private fun <T : Any> GroupBody.checkPages(
    name: String,
    emptyPage: (String?) -> T,
    list: (CircleCIAPIClientV2) -> Observable<T>
) {
    listOf(
        "null",
        "{}",
        """{"items":null}""",
        """{"items":{}}""",
        """{"items":[null]}""",
        """{"items":[42]}""",
        """{"items":[],"next_page_token":false}""",
        """{"items":[],"next_page_token":42}""",
        """{"items":[],"next_page_token":[]}""",
        """{"items":[],"next_page_token":{}}"""
    ).forEach { body ->
        test("$name rejects $body") {
            withPage(body) { list(it).test().assertFailure(JsonSyntaxException::class.java) }
        }
    }

    mapOf(
        """{"items":[]}""" to null,
        """{"items":[],"next_page_token":null}""" to null,
        """{"items":[],"next_page_token":" a+/b== "}""" to " a+/b== "
    ).forEach { (body, token) ->
        test("$name preserves pagination for $body") {
            withPage(body) { list(it).test().assertResult(emptyPage(token)) }
        }
    }
}

private fun withPage(body: String, check: (CircleCIAPIClientV2) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        check(CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2())
    }
}
