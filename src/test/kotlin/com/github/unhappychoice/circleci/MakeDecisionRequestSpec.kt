package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.MakeDecisionRequest
import com.google.gson.FieldNamingPolicy
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object MakeDecisionRequestSpec : Spek({
    val request = MakeDecisionRequest("{}", mapOf("build" to BuildInfo(42)))

    test("metadata uses the caller's field naming policy for nested properties") {
        val gson = GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create()

        assertEquals("""{"input":"{}","metadata":{"build":{"build_number":42}}}""", gson.toJson(request))
    }

    test("decoding preserves the input and exact numeric metadata") {
        val json = """{"input":"config","metadata":{"build":9007199254740993}}"""
        val decoded = Gson().fromJson(json, MakeDecisionRequest::class.java)

        assertEquals("config", decoded.input)
        assertEquals(9007199254740993L, (decoded.metadata?.get("build") as Number).toLong())
    }

    test("metadata uses the caller's registered serializer for nested values") {
        val serializer = JsonSerializer<BuildInfo> { build, _, _ -> JsonPrimitive("build-${build.buildNumber}") }
        val gson = GsonBuilder().registerTypeAdapter(BuildInfo::class.java, serializer).create()

        assertEquals("""{"input":"{}","metadata":{"build":"build-42"}}""", gson.toJson(request))
    }

    test("rejects duplicate nested metadata keys with a previous non-null value") {
        val json = """{"input":"{}","metadata":{"build":{"number":42,"number":null}}}"""

        assertThrows(JsonSyntaxException::class.java) { Gson().fromJson(json, MakeDecisionRequest::class.java) }
    }
})

private data class BuildInfo(val buildNumber: Int)
