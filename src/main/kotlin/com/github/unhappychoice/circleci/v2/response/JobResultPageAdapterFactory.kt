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
            JobListResponse::class.java -> gson.pageAdapter(Job::class.java, ::JobListResponse)
            TestsResponse::class.java -> gson.pageAdapter(TestsResponse.Test::class.java, ::TestsResponse)
            ArtifactListResponse::class.java -> gson.pageAdapter(Artifact::class.java, ::ArtifactListResponse)
            else -> return null
        }
        return adapter as TypeAdapter<T>
    }

    private inline fun <Item : Any, reified Page> Gson.pageAdapter(
        itemType: Class<Item>,
        crossinline page: (List<Item>, String?) -> Page
    ): TypeAdapter<Page> = object : TypeAdapter<Page>() {
        private val delegate = getDelegateAdapter(this@JobResultPageAdapterFactory, TypeToken.get(Page::class.java))
        private val itemAdapter = getAdapter(itemType)
        private val tokenAdapter = StrictStringAdapter().nullSafe()

        override fun read(reader: JsonReader): Page {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException("Expected a job result page object")
            var items: List<Item>? = null
            var token: String? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "items" -> items = reader.readItems(itemAdapter)
                    "next_page_token" -> token = tokenAdapter.read(reader)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            return page(items ?: throw JsonSyntaxException("Missing items array in job result page"), token)
        }

        override fun write(writer: JsonWriter, value: Page) = delegate.write(writer, value)
    }
}

private fun <Item : Any> JsonReader.readItems(adapter: TypeAdapter<Item>): List<Item> = buildList {
    if (peek() != JsonToken.BEGIN_ARRAY) throw JsonSyntaxException("Expected an array at $path")
    beginArray()
    while (hasNext()) {
        if (peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException("Expected a job result object at $path")
        add(adapter.read(this@readItems))
    }
    endArray()
}
