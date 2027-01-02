package com.github.unhappychoice.circleci.v1.response

import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.StrictStringAdapter
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(EnvironmentVariableAdapterFactory::class, nullSafe = false)
data class EnvironmentVariable(
    @JsonAdapter(StrictStringAdapter::class) val name: String,
    @JsonAdapter(StrictStringAdapter::class)
    @Redacted val value: String
) {
    override fun toString() = redactedToString(this)
}

internal class EnvironmentVariableAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val result = delegate.read(reader) ?: throw JsonParseException("Expected a non-null environment variable")
                val variable = result as EnvironmentVariable
                required("name", variable.name)
                required("value", variable.value)
                return result
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun required(field: String, value: String?) {
        if (value == null) throw JsonParseException("Expected a non-null environment variable field: $field")
    }
}
