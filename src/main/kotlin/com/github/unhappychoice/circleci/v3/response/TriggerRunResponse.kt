package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.requireIdentifier
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import java.lang.reflect.Type

@JsonAdapter(TriggerRunResponseDeserializer::class, nullSafe = false)
data class TriggerRunResponse(val data: Data) {
    data class Data @JvmOverloads constructor(val id: String, val references: References? = null) {
        @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(id: String = this.id): Data = copy(id, references)
    }

    @JsonAdapter(RunReferencesDeserializer::class)
    data class References(val project: Project)

    data class Project(val id: String)
}

internal class TriggerRunResponseDeserializer : JsonDeserializer<TriggerRunResponse> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): TriggerRunResponse {
        val data = (json as? JsonObject)?.get("data") as? JsonObject
            ?: throw JsonSyntaxException("Expected run data to be an object")

        data.requireIdentifier("id", "run")
        return TriggerRunResponse(context.deserialize(data, TriggerRunResponse.Data::class.java))
    }
}
