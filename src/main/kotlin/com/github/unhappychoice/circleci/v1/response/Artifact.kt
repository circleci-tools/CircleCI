package com.github.unhappychoice.circleci.v1.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(ArtifactAdapterFactory::class, nullSafe = false)
data class Artifact(
  val nodeIndex: Int,
  val path: String,
  val prettyPath: String,
  @Redacted val url: String
) {
  override fun toString() = redactedToString(this)
}

internal class ArtifactAdapterFactory : TypeAdapterFactory {
  override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
    if (type.rawType != Artifact::class.java) return null
    val decoder = gson.getAdapter(ArtifactFields::class.java)
    val delegate = gson.getDelegateAdapter(this, type)
    return object : TypeAdapter<T>() {
      @Suppress("UNCHECKED_CAST")
      override fun read(reader: JsonReader): T {
        val fields = decoder.read(reader) ?: throw JsonSyntaxException("Expected a non-null artifact")
        return fields.toArtifact() as T
      }

      override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
    }
  }
}

private class ArtifactFields(
  private val nodeIndex: Int? = null,
  private val path: String? = null,
  private val prettyPath: String? = null,
  private val url: String? = null
) {
  fun toArtifact() = Artifact(
    nodeIndex ?: throw missingField("node_index"),
    path ?: throw missingField("path"),
    prettyPath ?: throw missingField("pretty_path"),
    url ?: throw missingField("url")
  )

  private fun missingField(name: String) = JsonSyntaxException("Expected a non-null artifact field: $name")
}
