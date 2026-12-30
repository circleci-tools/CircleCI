package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.requireIdentifier
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import java.lang.reflect.Type

internal class RunReferencesDeserializer : JsonDeserializer<Any> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): Any {
        val references = json as? JsonObject ?: throw JsonSyntaxException("Expected run references to be an object")
        val project = references.get("project") as? JsonObject
            ?: throw JsonSyntaxException("Expected a project object in run references")
        val id = project.requireIdentifier("id", "project")

        return when (type) {
            TriggerRunResponse.References::class.java -> TriggerRunResponse.References(TriggerRunResponse.Project(id))
            RunListResponse.References::class.java -> RunListResponse.References(
                event = context.deserialize(references.get("event"), RunListResponse.Event::class.java),
                project = RunListResponse.Project(id)
            )
            else -> throw JsonSyntaxException("Unexpected run references type: $type")
        }
    }
}
