package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.requireIdentifier
import com.github.unhappychoice.circleci.v3.response.RunListResponse.Attributes
import com.github.unhappychoice.circleci.v3.response.RunListResponse.References
import com.github.unhappychoice.circleci.v3.response.RunListResponse.RunSummary
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import java.lang.reflect.Type

internal class RunSummaryDeserializer : JsonDeserializer<RunSummary> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): RunSummary {
        val entry = json as? JsonObject ?: throw JsonSyntaxException("Expected a run listing entry to be an object")
        return RunSummary(
            id = entry.requireIdentifier("id", "run"),
            attributes = context.deserialize<Attributes>(entry.get("attributes"), Attributes::class.java)
                ?: throw JsonSyntaxException("Expected attributes in run listing entry"),
            references = context.deserialize(entry.get("references"), References::class.java)
        )
    }
}
