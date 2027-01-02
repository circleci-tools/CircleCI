package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.TriggerNewBuildRequest
import com.github.unhappychoice.circleci.v1.request.TriggerNewBuildWithBranchRequest
import com.google.gson.FieldNamingPolicy
import com.google.gson.GsonBuilder
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyBuildParametersHttpSpec : Spek({
    val gson = GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create()

    test("build parameters use the caller's naming policy for nested values") {
        val parameters = mapOf("options" to BuildOptions(2))
        val expected = """{"build_parameters":{"options":{"retry_count":2}}}"""
        assertEquals(expected, gson.toJson(TriggerNewBuildRequest(buildParameters = parameters)))
        assertEquals(expected, gson.toJson(TriggerNewBuildWithBranchRequest(buildParameters = parameters)))
    }

    val cases = mapOf(
        "numeric parameters" to """{"build_parameters":{"marker":9007199254740993,"threshold":0.1234567890123456789}}""",
        "omitted parameters" to "{}"
    )

    cases.forEach { (description, json) ->
        fun assertParameters(parameters: Map<String, Any?>?) {
            if (json == "{}") {
                assertNull(parameters)
            } else {
                requireNotNull(parameters)
                assertEquals("9007199254740993", (parameters.getValue("marker") as Number).toString())
                assertEquals("0.1234567890123456789", (parameters.getValue("threshold") as Number).toString())
            }
        }

        test("triggerNewBuild preserves $description after decoding") {
            val request = gson.fromJson(json, TriggerNewBuildRequest::class.java)
            assertParameters(request.buildParameters)
            assertEquals(json, buildRequestBody {
                it.client().triggerNewBuild("org", "repo", request).blockingSingle()
            })
        }

        test("triggerNewBuildWithBranch preserves $description after decoding") {
            val request = gson.fromJson(json, TriggerNewBuildWithBranchRequest::class.java)
            assertParameters(request.buildParameters)
            assertEquals(json, buildRequestBody {
                it.client1_1().triggerNewBuildWithBranch("github", "org", "repo", "main", request).blockingSingle()
            })
        }
    }
})

private fun buildRequestBody(send: (CircleCIAPIClient) -> Unit): String =
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = """{"build_num":42}"""))
        send(CircleCIAPIClient("test-token", server.url("/api/").toString()))
        requireNotNull(server.takeRequest().body).utf8()
    }

private data class BuildOptions(val retryCount: Int)
