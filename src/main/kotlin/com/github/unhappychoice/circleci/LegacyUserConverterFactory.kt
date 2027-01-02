package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.User
import com.google.gson.JsonSyntaxException
import okhttp3.ResponseBody
import retrofit2.Converter
import retrofit2.Retrofit
import java.lang.reflect.Type

// Only /me returns a full user. Build.canceler can contain a partial profile.
internal object LegacyUserConverterFactory : Converter.Factory() {
  override fun responseBodyConverter(
    type: Type,
    annotations: Array<Annotation>,
    retrofit: Retrofit
  ): Converter<ResponseBody, User>? {
    if (type != User::class.java) return null
    val delegate = retrofit.nextResponseBodyConverter<UserResponse>(this, UserResponse::class.java, annotations)
    return Converter { body -> delegate.convert(body).required("user").toUser() }
  }
}

private class UserResponse(
  private val avatarUrl: String? = null,
  private val login: String? = null,
  private val name: String? = null,
  private val projects: Map<String, Map<String, Any?>?>? = null,
  private val selectedEmail: String? = null,
  private val pusherId: String? = null
) {
  fun toUser() = User(
    avatarUrl.required("avatar_url"),
    login.required("login"),
    name.required("name"),
    projects.required("projects").mapValues { (_, project) ->
      project.required("project").mapValues { (_, value) -> value.required("project setting") }
    },
    selectedEmail.required("selected_email"),
    pusherId.required("pusher_id")
  )
}

private fun <T : Any> T?.required(field: String): T =
  this ?: throw JsonSyntaxException("Missing or null $field in /me response")
