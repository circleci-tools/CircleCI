package com.github.unhappychoice.circleci

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException

internal fun JsonObject?.requireIdentifier(field: String, resource: String): String {
    val id = this?.get(field)
    if (id !is JsonPrimitive || !id.isString || id.asString.isBlank()) {
        throw JsonSyntaxException("Expected a nonblank string $resource ID")
    }
    return id.asString
}
