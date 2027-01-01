package com.github.unhappychoice.circleci.v1.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(TestMetadataResponseAdapterFactory::class, nullSafe = false)
data class TestMetadataResponse(
    val tests: List<TestMetadata>
)

internal class TestMetadataResponseAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (type.rawType != TestMetadataResponse::class.java) return null
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val response = delegate.read(reader)
                if (response !is TestMetadataResponse) throw JsonSyntaxException("Expected a test metadata object")
                val tests: List<TestMetadata?>? = response.tests
                if (tests == null) throw JsonSyntaxException("Expected a non-null tests array in test metadata")
                val index = tests.indexOf(null)
                if (index >= 0) throw JsonSyntaxException("Expected a non-null test at tests[$index]")
                return response
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}
