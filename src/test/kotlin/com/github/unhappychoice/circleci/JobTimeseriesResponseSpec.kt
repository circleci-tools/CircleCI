package com.github.unhappychoice.circleci

import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.spekframework.spek2.Spek

object JobTimeseriesResponseSpec : Spek({
    fun assertInvalid(body: String) {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = body))
            val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
            client.getJobTimeseries("gh/example/project", "ci").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    listOf(
        "null", "{}", """{"items":[]}""", """{"next_page_token":null}""",
        """{"items":null,"next_page_token":null}""", """{"items":[null],"next_page_token":null}""",
        """{"items":[],"next_page_token":42}"""
    ).forEach { body ->
        test("rejects malformed job time series page $body") { assertInvalid(body) }
    }

    val fields = mapOf(
        "item" to listOf("name", "min_started_at", "max_ended_at", "timestamp", "metrics"),
        "metrics" to listOf(
            "total_runs", "failed_runs", "successful_runs", "throughput",
            "median_credits_used", "total_credits_used", "duration_metrics"
        ),
        "duration_metrics" to listOf("min", "median", "max", "p95", "total")
    )
    fields.forEach { (section, keys) ->
        keys.forEach { key ->
            val variants = if (section == "duration_metrics") listOf("missing") else listOf("missing", "null")
            variants.forEach { variant ->
                test("rejects the entire page when $section.$key is $variant in a later item") {
                    val item = jobTimeseriesItem("test")
                    val target = when (section) {
                        "item" -> item
                        "metrics" -> item.getAsJsonObject("metrics")
                        else -> item.getAsJsonObject("metrics").getAsJsonObject("duration_metrics")
                    }
                    if (variant == "missing") target.remove(key) else target.add(key, JsonNull.INSTANCE)
                    assertInvalid("""{"items":[${jobTimeseriesItem("build")},$item],"next_page_token":null}""")
                }
            }
        }
    }
})

internal fun jobTimeseriesItem(name: String) = JsonParser.parseString(
    """
    {
      "name": "$name",
      "min_started_at": "2025-01-01T01:00:00Z",
      "max_ended_at": "2025-01-01T02:00:00Z",
      "timestamp": "2025-01-01T00:00:00Z",
      "metrics": {
        "total_runs": 0, "failed_runs": 0, "successful_runs": 0, "throughput": 0,
        "median_credits_used": 0, "total_credits_used": 0,
        "duration_metrics": {"min":null,"median":null,"max":null,"p95":null,"total":null}
      }
    }
    """
).asJsonObject
