package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.github.unhappychoice.circleci.v2.response.Artifact.ArtifactListResponse
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal class JobResultPageAdapterFactory : TypeAdapterFactory {
    @Suppress("UNCHECKED_CAST")
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val adapter = when (type.rawType) {
            JobListResponse::class.java -> gson.page(JobListResponse::class.java, Job::class.java, ::JobListResponse)
            TestsResponse::class.java -> gson.page(TestsResponse::class.java, TestsResponse.Test::class.java, ::TestsResponse)
            ArtifactListResponse::class.java -> gson.page(ArtifactListResponse::class.java, Artifact::class.java, ::ArtifactListResponse)
            else -> return null
        }
        return adapter as TypeAdapter<T>
    }

    private fun <P, I : Any> Gson.page(page: Class<P>, item: Class<I>, create: (List<I>, String?) -> P) =
        JobResultPageAdapter(getDelegateAdapter(this@JobResultPageAdapterFactory, TypeToken.get(page)), getAdapter(item), create)
}

private class JobResultPageAdapter<P, I : Any>(
    private val delegate: TypeAdapter<P>,
    private val itemAdapter: TypeAdapter<I>,
    private val create: (List<I>, String?) -> P
) : TypeAdapter<P>() {
    private val tokenAdapter = StrictStringAdapter().nullSafe()

    override fun read(reader: JsonReader): P {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException("Expected a job result page at ${reader.path}")
        var items: List<I>? = null
        var token: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "items" -> items = readItems(reader)
                "next_page_token" -> token = tokenAdapter.read(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return create(items ?: throw JsonSyntaxException("Missing items in job result page"), token)
    }

    override fun write(writer: JsonWriter, value: P) = delegate.write(writer, value)

    private fun readItems(reader: JsonReader): List<I> = buildList {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) throw JsonSyntaxException("Expected an array at ${reader.path}")
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.NULL) throw JsonSyntaxException("Expected a non-null job result item at ${reader.path}")
            add(itemAdapter.read(reader))
        }
        reader.endArray()
    }
}
