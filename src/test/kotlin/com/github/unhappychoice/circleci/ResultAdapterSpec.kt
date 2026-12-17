package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ContextEnvironmentVariableUpdateResult
import com.github.unhappychoice.circleci.v2.response.PipelineRunResult
import com.github.unhappychoice.circleci.v2.response.ResultAdapterFactory
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object ResultAdapterSpec : Spek({
    val gson = Gson()

    test("skips nested unknown fields and accepts an acknowledgment when updated_at is missing") {
        val json = """
            {
              "variable": "VAR",
              "created_at": "invalid",
              "context_id": "context-id",
              "extra": [{"updated_at": "invalid", "message": "Ignored"}],
              "message": "Updated"
            }
        """.trimIndent()

        assertEquals(
            ContextEnvironmentVariableUpdateResult.Acknowledgment("Updated"),
            gson.fromJson(json, ContextEnvironmentVariableUpdateResult::class.java)
        )
    }

    test("preserves Gson serialization for the declared pipeline result type") {
        val result = PipelineRunResult.Skipped("Skipped")

        assertEquals("{}", gson.toJson(result, PipelineRunResult::class.java))
        assertEquals("""{"message":"Skipped"}""", gson.toJson(result))
    }

    test("leaves concrete result types to Gson") {
        assertNull(ResultAdapterFactory().create(gson, TypeToken.get(PipelineRunResult.Skipped::class.java)))
    }
})
