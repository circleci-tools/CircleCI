package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class PageAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val items: (T) -> List<*>? = when (type.rawType) {
            PipelineListResponse::class.java -> { page -> (page as PipelineListResponse).items }
            WorkflowListResponse::class.java -> { page -> (page as WorkflowListResponse).items }
            else -> return null
        }
        return PageAdapter(gson.getDelegateAdapter(this, type), items)
    }

    private class PageAdapter<T>(
        private val delegate: TypeAdapter<T>,
        private val items: (T) -> List<*>?
    ) : TypeAdapter<T>() {
        override fun read(reader: JsonReader): T {
            val page = delegate.read(reader) ?: throw JsonSyntaxException("Expected a page object")
            val entries = items(page)
            if (entries == null || null in entries) {
                throw JsonSyntaxException("Expected an array of non-null objects in items")
            }
            return page
        }

        override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
    }
}
