package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

data class TestsResponse(
    val items: List<Test>,
    @SerializedName("next_page_token") val nextPageToken: String?
) {
    @JsonAdapter(JobTestDeserializer::class, nullSafe = false)
    data class Test(
        val message: String?,
        val source: String,
        @SerializedName("run_time") val runTime: Double,
        val file: String,
        val result: String,
        val name: String,
        val classname: String
    )
}

internal class JobTestDeserializer : JsonDeserializer<TestsResponse.Test> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): TestsResponse.Test {
        val entry = json as? JsonObject ?: throw JsonSyntaxException("Expected a job test object")
        val runTime = entry.get("run_time") as? JsonPrimitive
        if (runTime == null || !runTime.isNumber) throw JsonSyntaxException("Expected a numeric run_time in job test")
        return TestsResponse.Test(
            message = context.deserialize(entry.get("message"), String::class.java),
            source = entry.requiredString("source"),
            runTime = runTime.asDouble,
            file = entry.requiredString("file"),
            result = entry.requiredString("result"),
            name = entry.requiredString("name"),
            classname = entry.requiredString("classname")
        )
    }

    private fun JsonObject.requiredString(field: String): String {
        val value = get(field) as? JsonPrimitive
        if (value == null || !value.isString) throw JsonSyntaxException("Expected a string $field in job test")
        return value.asString
    }
}
