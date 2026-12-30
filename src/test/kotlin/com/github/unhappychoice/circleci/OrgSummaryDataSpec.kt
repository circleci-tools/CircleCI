package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.OrgSummaryData
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

private const val projectValues = """"total_runs":2,"total_duration_secs":30,"total_credits_used":5,"success_rate":1"""
private const val orgValues = """{$projectValues,"throughput":2}"""
internal const val orgSummaryJson = """{
    "org_data":{"metrics":$orgValues,"trends":$orgValues},
    "org_project_data":[{"project_name":"frontend","metrics":{$projectValues},"trends":{$projectValues}}],
    "all_projects":["frontend"]
}"""

object OrgSummaryDataSpec : Spek({
    fun MockWebServer.summary(body: String) = run {
        start()
        enqueue(MockResponse(body = body))
        CircleCIAPIClient("test-token", url("/api/").toString()).clientV2().getOrgSummaryData("gh/example")
    }

    fun requiredFields(path: String, vararg fields: String, parent: (JsonObject) -> JsonObject) {
        fields.forEach { field ->
            listOf("missing", "null").forEach { invalid ->
                test("rejects $invalid $path$field without emitting a summary") {
                    val json = JsonParser.parseString(orgSummaryJson).asJsonObject
                    if (invalid == "missing") parent(json).remove(field) else parent(json).add(field, JsonNull.INSTANCE)

                    MockWebServer().use { server ->
                        server.summary(json.toString()).test().assertFailure(JsonSyntaxException::class.java)
                    }
                }
            }
        }
    }

    requiredFields("", "org_data", "org_project_data") { it }
    requiredFields("org_data.", "metrics", "trends") { it.getAsJsonObject("org_data") }
    requiredFields("org_project_data[0].", "metrics", "trends") { it.getAsJsonArray("org_project_data")[0].asJsonObject }

    test("rejects a null organization summary without emitting a value") {
        MockWebServer().use { server ->
            server.summary("null").test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("preserves the organization summary JSON when serialized") {
        val gson = Gson()
        val json = JsonParser.parseString(orgSummaryJson)
        val summary = gson.fromJson(json, OrgSummaryData::class.java)
        assertEquals(json, gson.toJsonTree(summary))
    }

    test("rejects a null entry after a valid project") {
        val json = JsonParser.parseString(orgSummaryJson).asJsonObject
        json.getAsJsonArray("org_project_data").add(JsonNull.INSTANCE)
        MockWebServer().use { server ->
            server.summary(json.toString()).test().assertFailure(JsonSyntaxException::class.java)
        }
    }

    test("decodes organization and project metrics and trends") {
        MockWebServer().use { server ->
            val summary = server.summary(orgSummaryJson).blockingSingle()
            assertEquals(2L, summary.orgData.metrics.totalRuns)
            assertEquals(2f, summary.orgData.trends.throughput)
            assertEquals(5L, summary.orgProjectData.single().metrics.totalCreditsUsed)
            assertEquals(30f, summary.orgProjectData.single().trends.totalDurationSecs)
            assertEquals(listOf("frontend"), summary.allProjects)
        }
    }

    test("accepts an empty project list and null all_projects") {
        val json = JsonParser.parseString(orgSummaryJson).asJsonObject
        json.getAsJsonArray("org_project_data").remove(0)
        json.add("all_projects", JsonNull.INSTANCE)
        MockWebServer().use { server ->
            val summary = server.summary(json.toString()).blockingSingle()
            assertEquals(0, summary.orgProjectData.size)
            assertNull(summary.allProjects)
        }
    }
})
