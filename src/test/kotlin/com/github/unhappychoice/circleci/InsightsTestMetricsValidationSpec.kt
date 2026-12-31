package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.TestMetricsResponse
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.spekframework.spek2.Spek

internal const val emptyTestMetrics = """
    {
      "average_test_count": 0, "most_failed_tests": [], "most_failed_tests_extra": 0,
      "slowest_tests": [], "slowest_tests_extra": 0, "total_test_runs": 0, "test_runs": []
    }
"""

object InsightsTestMetricsValidationSpec : Spek({
    fun request(body: String) = MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = body))
        CircleCIAPIClient("token", server.url("/api/").toString()).clientV2()
            .getProjectWorkflowTestMetrics("gh/example/project", "ci").test()
    }

    test("accepts empty lists and explicit zero counters") {
        request(emptyTestMetrics).assertResult(TestMetricsResponse(0, emptyList(), 0, emptyList(), 0, 0, emptyList()))
    }

    listOf("{}", "null", "[]").forEach { body ->
        test("rejects invalid test metrics ($body)") {
            request(body).assertFailure(JsonSyntaxException::class.java)
        }
    }

    val metrics = JsonParser.parseString(emptyTestMetrics).asJsonObject
    test("rejects a numeric string for total_test_runs") {
        val body = metrics.deepCopy()
        body.addProperty("total_test_runs", "0")
        request(body.toString()).assertFailure(JsonSyntaxException::class.java)
    }

    listOf("0.5", "9223372036854775808").forEach { count ->
        test("rejects total_test_runs outside the Long domain ($count)") {
            val body = metrics.deepCopy()
            body.add("total_test_runs", JsonParser.parseString(count))
            request(body.toString()).assertFailure(JsonSyntaxException::class.java)
        }
    }

    val ranked = """{"test_name":"example","failed_runs":0,"total_runs":0,"flaky":false}"""
    val run = """
        {"pipeline_number":1,"workflow_id":null,"success_rate":0,
         "test_counts":{"error":0,"failure":0,"skipped":0,"success":0,"total":0}}
    """
    listOf("most_failed_tests", "slowest_tests", "test_runs").forEach { field ->
        metrics.getAsJsonArray(field).add(JsonParser.parseString(if (field == "test_runs") run else ranked))
        test("rejects a null element in $field") {
            val body = metrics.deepCopy()
            body.getAsJsonArray(field).add(JsonNull.INSTANCE)
            request(body.toString()).assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("rejects a numeric test_name") {
        val body = metrics.deepCopy()
        body.getAsJsonArray("most_failed_tests")[0].asJsonObject.addProperty("test_name", 1)
        request(body.toString()).assertFailure(JsonSyntaxException::class.java)
    }

    test("accepts zero nested counts and a null workflow ID") {
        request(metrics.toString()).assertComplete().assertNoErrors().assertValue { response ->
            response.testRuns.single().workflowId == null && response.testRuns.single().testCounts.total == 0L
        }
    }

    fun checkRequired(path: String, fields: Set<String>, select: (JsonObject) -> JsonObject) {
        fields.forEach { field ->
            listOf("missing", "null").forEach { invalid ->
                test("rejects $invalid $path$field") {
                    val body = metrics.deepCopy()
                    val entry = select(body)
                    if (invalid == "missing") entry.remove(field) else entry.add(field, JsonNull.INSTANCE)
                    request(body.toString()).assertFailure(JsonSyntaxException::class.java)
                }
            }
        }
    }

    checkRequired("", metrics.keySet()) { it }
    listOf("most_failed_tests", "slowest_tests").forEach { field ->
        checkRequired("$field.", setOf("failed_runs", "total_runs", "test_name")) { it.getAsJsonArray(field)[0].asJsonObject }
    }
    checkRequired("test_runs.", setOf("pipeline_number", "success_rate", "test_counts")) {
        it.getAsJsonArray("test_runs")[0].asJsonObject
    }
    checkRequired("test_counts.", setOf("error", "failure", "skipped", "success", "total")) {
        it.getAsJsonArray("test_runs")[0].asJsonObject.getAsJsonObject("test_counts")
    }
})
