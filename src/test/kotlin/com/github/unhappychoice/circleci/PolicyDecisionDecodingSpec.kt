package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.MakeDecisionRequest
import com.github.unhappychoice.circleci.v2.response.Decision
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import retrofit2.converter.gson.GsonConverterFactory

object PolicyDecisionDecodingSpec : Spek({
    val passingDecision = """{"status":"PASS"}"""
    val failingDecision = """
        {
            "status": "HARD_FAIL",
            "enabled_rules": ["require_tests", "recommend_docs"],
            "hard_failures": [{"rule": "require_tests", "reason": "Tests are missing"}],
            "soft_failures": [{"rule": "recommend_docs", "reason": "Docs are missing"}],
            "reason": "Policy checks failed"
        }
    """.trimIndent()
    val failed = Decision(
        status = "HARD_FAIL",
        enabledRules = listOf("require_tests", "recommend_docs"),
        hardFailures = listOf(Decision.RuleFailure("require_tests", "Tests are missing")),
        softFailures = listOf(Decision.RuleFailure("recommend_docs", "Docs are missing")),
        reason = "Policy checks failed"
    )
    val logId = "aecac64d-77c2-4188-9b24-9af08159ccf6"
    val log = """{"id":"$logId","decision":$failingDecision,"time_taken_ms":12}"""
    val request = MakeDecisionRequest("{}", null)

    test("decodes an empty decision log array") {
        val logs = decisionClient("[]").getDecisionLogs("owner-id", "config").blockingFirst()
        assertTrue(logs.isEmpty())
    }

    test("decodes a populated decision log array") {
        val logs = decisionClient("[$log]").getDecisionLogs("owner-id", "config").blockingFirst()
        assertEquals(logId, logs.single().id)
        assertEquals(failed, logs.single().decision)
    }

    test("decodes a single log with a nested decision") {
        val result = decisionClient(log).getDecisionLog("owner-id", "config", logId).blockingFirst()
        assertEquals(logId, result.id)
        assertEquals(12L, result.timeTakenMs)
        assertEquals(failed, result.decision)
    }

    test("decodes and copies single and listed logs without an ID") {
        val json = """{"decision":$passingDecision}"""
        val single = decisionClient(json).getDecisionLog("owner-id", "config", logId).blockingFirst()
        val listed = decisionClient("[$json]").getDecisionLogs("owner-id", "config").blockingFirst().single()

        listOf(single, listed).forEach { result ->
            assertNull(result.id)
            assertEquals("PASS", result.decision?.status)
            assertEquals(result, result.copy())
        }
    }

    test("decodes and copies single and listed logs without a decision") {
        val json = """{"id":"$logId"}"""
        val single = decisionClient(json).getDecisionLog("owner-id", "config", logId).blockingFirst()
        val listed = decisionClient("[$json]").getDecisionLogs("owner-id", "config").blockingFirst().single()

        listOf(single, listed).forEach { result ->
            assertEquals(logId, result.id)
            assertNull(result.decision)
            assertEquals(result, result.copy())
        }
    }

    test("preserves numeric metadata values when decoding a decision log") {
        val metadataLog = """
            {"id":"$logId","decision":$passingDecision,"metadata":{"build_num":42,"marker":9007199254740993}}
        """.trimIndent()
        val result = decisionClient(metadataLog).getDecisionLog("owner-id", "config", logId).blockingFirst()
        val metadata = requireNotNull(result.metadata)
        assertEquals("42", (metadata.getValue("build_num") as Number).toString())
        assertEquals("9007199254740993", (metadata.getValue("marker") as Number).toString())
    }

    test("preserves decoded metadata and redacts it when stringifying decision logs") {
        val confidentialValue = "synthetic-confidential-value"
        val metadataLog = """{"id":"$logId","decision":$passingDecision,"metadata":{"token":"$confidentialValue"}}"""
        val result = decisionClient(metadataLog).getDecisionLog("owner-id", "config", logId).blockingFirst()
        val logs = decisionClient("[$metadataLog]").getDecisionLogs("owner-id", "config").blockingFirst()

        assertEquals(mapOf("token" to confidentialValue), result.metadata)
        assertEquals(result, logs.single())
        listOf(result.toString(), logs.toString()).forEach { description ->
            assertTrue(description.contains("metadata=[REDACTED]"))
            assertFalse(description.contains(confidentialValue))
        }
    }

    test("replaces null metadata values in entry arrays without losing numeric precision") {
        val metadataLog = """{"metadata":[["marker",null],["marker",9007199254740993]]}"""
        val result = decisionClient(metadataLog).getDecisionLog("owner-id", "config", logId).blockingFirst()
        assertEquals("9007199254740993", (result.metadata?.get("marker") as Number).toString())
    }

    val invalidDecisions = listOf("{}", """{"status":null}""") + listOf("hard_failures", "soft_failures").flatMap { field ->
        listOf(
            "null",
            "{}",
            """{"rule":"require_tests"}""",
            """{"reason":"Missing tests"}""",
            """{"rule":null,"reason":"Missing tests"}""",
            """{"rule":"require_tests","reason":null}"""
        ).map { failure -> """{"status":"HARD_FAIL","$field":[$failure]}""" }
    }

    invalidDecisions.forEach { json ->
        test("rejects an incomplete direct decision $json") {
            decisionClient(json).makeDecision("owner-id", "config", request)
                .test().assertNoValues().assertError(JsonParseException::class.java)
        }

        test("rejects an incomplete nested decision $json") {
            val body = """{"decision":$json}"""
            decisionClient(body).getDecisionLog("owner-id", "config", logId)
                .test().assertNoValues().assertError(JsonParseException::class.java)
            decisionClient("[$body]").getDecisionLogs("owner-id", "config")
                .test().assertNoValues().assertError(JsonParseException::class.java)
        }
    }

    test("serializes a decision with hard and soft failures using the API field names") {
        assertEquals(JsonParser.parseString(failingDecision), Gson().toJsonTree(failed))
    }

    test("decodes a direct decision with rule failures") {
        val decision = decisionClient(failingDecision).makeDecision("owner-id", "config", request).blockingFirst()
        assertEquals(failed, decision)
    }

    test("decodes a direct decision with only the required status") {
        val decision = decisionClient(passingDecision).makeDecision("owner-id", "config", request).blockingFirst()
        assertEquals("PASS", decision.status)
        assertNull(decision.enabledRules)
        assertNull(decision.hardFailures)
        assertNull(decision.softFailures)
        assertNull(decision.reason)
    }
})

private fun decisionClient(json: String): CircleCIAPIClientV2 = Retrofit.Builder()
    .baseUrl("https://example.com/api/v2/")
    .client(OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(json.toResponseBody())
            .build()
    }.build())
    .addConverterFactory(GsonConverterFactory.create())
    .addCallAdapterFactory(RxJava3CallAdapterFactory.createSynchronous())
    .build()
    .create(CircleCIAPIClientV2::class.java)
