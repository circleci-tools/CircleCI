package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.v3.response.RunListResponse.WorkflowSummary
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type

internal class WorkflowSummaryDeserializer : JsonDeserializer<WorkflowSummary> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): WorkflowSummary {
        val summary = json as? JsonObject ?: throw JsonSyntaxException("Expected a workflow summary object")
        return WorkflowSummary(
            items = context.required(summary, "items"),
            countByPhase = context.required(summary, "count_by_phase"),
            countByOutcome = context.required(summary, "count_by_outcome"),
            totalCount = context.required(summary, "total_count"),
            isTruncated = context.required(summary, "is_truncated")
        )
    }

    private inline fun <reified T : Any> JsonDeserializationContext.required(summary: JsonObject, field: String): T =
        deserialize<T>(summary.get(field), object : TypeToken<T>() {}.type)
            ?: throw JsonSyntaxException("Expected $field in workflow summary")
}
