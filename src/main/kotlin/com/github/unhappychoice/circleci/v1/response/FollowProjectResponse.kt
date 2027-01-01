package com.github.unhappychoice.circleci.v1.response

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import java.lang.reflect.Type

@JsonAdapter(FollowProjectResponseDeserializer::class, nullSafe = false)
data class FollowProjectResponse(
  val followed: Boolean,
  val firstBuild: Build?
)

internal class FollowProjectResponseDeserializer : JsonDeserializer<FollowProjectResponse> {
  override fun deserialize(
    json: JsonElement,
    type: Type,
    context: JsonDeserializationContext
  ): FollowProjectResponse {
    val response = json as? JsonObject ?: throw JsonSyntaxException("Expected a project follow response object")
    val followed = response.get("followed")
    if (followed !is JsonPrimitive || !followed.isBoolean) {
      throw JsonSyntaxException("Expected a boolean followed in project follow response")
    }
    return FollowProjectResponse(
      followed.asBoolean,
      context.deserialize(response.get("first_build"), Build::class.java)
    )
  }
}
