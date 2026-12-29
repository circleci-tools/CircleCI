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

@JsonAdapter(UserDeserializer::class, nullSafe = false)
data class User(
    val id: String,
    val login: String,
    val name: String,
    @SerializedName("avatar_url") val avatarUrl: String? = null
)

internal class UserDeserializer : JsonDeserializer<User> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): User {
        val user = json as? JsonObject ?: throw JsonSyntaxException("Expected a user object")
        return User(
            id = user.requiredString("id"),
            login = user.requiredString("login"),
            name = user.requiredString("name"),
            avatarUrl = context.deserialize(user.get("avatar_url"), String::class.java)
        )
    }

    private fun JsonObject.requiredString(field: String): String {
        val value = get(field) as? JsonPrimitive
        if (value == null || !value.isString) throw JsonSyntaxException("Expected a string $field in user")
        return value.asString
    }
}
