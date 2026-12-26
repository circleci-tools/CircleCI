package com.github.unhappychoice.circleci.v3.response

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException

internal fun JsonObject.requireRunId(): String {
    val id = get("id")
    if (id !is JsonPrimitive || !id.isString || id.asString.isBlank()) {
        throw JsonSyntaxException("Expected a nonblank string run ID")
    }
    return id.asString
}
