package com.github.unhappychoice.circleci

import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.spekframework.spek2.Spek

object InsightsEntryHttpSpec : Spek({
    val project = "gh/example/project"
    val metric = """
        {
          "name": "build",
          "metrics": {
            "total_runs": 0, "successful_runs": 0, "failed_runs": 0,
            "success_rate": 0, "throughput": 0, "duration_metrics": {}
          }
        }
    """.trimIndent()
    val job = JsonParser.parseString(metric).asJsonObject.apply {
        getAsJsonObject("metrics").addProperty("total_credits_used", 0)
    }
    val run = """{"id":"1","created_at":"2024-01-01T00:00:00Z","credits_used":0}"""

    fun checkEntry(endpoint: String, entry: String, request: CircleCIAPIClientV2.() -> Observable<*>) {
        fun decode(items: String) = MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"items":[$items]}"""))
            CircleCIAPIClient("token", server.url("/api/").toString()).clientV2().request().test()
        }

        test("$endpoint accepts explicit zeros and omitted nullable fields") {
            decode(entry).assertValueCount(1).assertComplete().assertNoErrors()
        }

        val item = JsonParser.parseString(entry).asJsonObject
        val nested = item.getAsJsonObject("metrics")?.keySet().orEmpty()
        (item.keySet() + nested).forEach { field ->
            listOf("missing", "null").forEach { state ->
                test("$endpoint rejects a second entry with $state $field") {
                    val invalid = item.deepCopy()
                    val parent = if (field in nested) invalid.getAsJsonObject("metrics") else invalid
                    if (state == "missing") parent.remove(field) else parent.add(field, JsonNull.INSTANCE)
                    decode("$entry,$invalid").assertNoValues().assertError(JsonSyntaxException::class.java)
                }
            }
        }
    }

    checkEntry("workflow metrics", metric) { getProjectWorkflowMetrics(project) }
    checkEntry("job metrics", job.toString()) { getProjectWorkflowJobMetrics(project, "build") }
    checkEntry("workflow runs", run) { getProjectWorkflowRuns(project, "build") }
})
