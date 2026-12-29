package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.GetUsageExportJobStatus
import com.github.unhappychoice.circleci.v2.response.UsageExportAdapterFactory
import com.github.unhappychoice.circleci.v2.response.UsageExportJob
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object UsageExportAdapterSpec : Spek({
    val gson = Gson()

    listOf(UsageExportJob::class.java, GetUsageExportJobStatus::class.java).forEach { type ->
        test("rejects a null ${type.simpleName} response") {
            val error = assertThrows(JsonParseException::class.java) { gson.fromJson("null", type) }
            assertEquals("Expected a non-null usage export job", error.message)
        }
    }

    test("serializes a usage export job with its date range and download URLs") {
        val job = UsageExportJob("id", "completed", "start", "end", listOf("https://example.com/export"))
        val expected = """
            {
              "usage_export_job_id": "id",
              "state": "completed",
              "start": "start",
              "end": "end",
              "download_urls": ["https://example.com/export"]
            }
        """.trimIndent()
        assertEquals(JsonParser.parseString(expected), gson.toJsonTree(job))
    }

    test("serializes a failed usage export status with its error reason") {
        val status = GetUsageExportJobStatus("id", "failed", emptyList(), "error")
        val expected = """{"usage_export_job_id":"id","state":"failed","download_urls":[],"error_reason":"error"}"""
        assertEquals(JsonParser.parseString(expected), gson.toJsonTree(status))
    }

    test("leaves unrelated values unchanged") {
        val adapter = UsageExportAdapterFactory().create(gson, TypeToken.get(String::class.java))
        assertEquals("value", adapter.fromJson("\"value\""))
    }
})
