package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(PipelineConfigDeserializer::class, nullSafe = false)
data class PipelineConfig(
    @Redacted val source: String,
    @Redacted val compiled: String,
    @SerializedName("setup-config") @Redacted val setupConfig: String?,
    @SerializedName("compiled-setup-config") @Redacted val compiledSetupConfig: String?
) {
    override fun toString() = redactedToString(this)
}

internal class PipelineConfigDeserializer : JsonDeserializer<PipelineConfig> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): PipelineConfig {
        val config = json as? JsonObject ?: throw JsonSyntaxException("Expected a pipeline configuration object")
        return PipelineConfig(
            source = config.requiredString("source"),
            compiled = config.requiredString("compiled"),
            setupConfig = context.deserialize(config.get("setup-config"), String::class.java),
            compiledSetupConfig = context.deserialize(config.get("compiled-setup-config"), String::class.java)
        )
    }

    private fun JsonObject.requiredString(field: String): String {
        val value = get(field) as? JsonPrimitive
        if (value == null || !value.isString) throw JsonSyntaxException("Expected a string $field in pipeline configuration")
        return value.asString
    }
}
