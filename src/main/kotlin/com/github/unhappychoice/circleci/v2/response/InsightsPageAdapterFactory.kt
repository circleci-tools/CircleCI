package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class InsightsPageAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val page = delegate.read(reader)
                val items: List<*>? = when (page) {
                    is WorkflowMetricsResponse -> page.items
                    is WorkflowRunsResponse -> page.items
                    is JobMetricsResponse -> page.items
                    else -> throw JsonSyntaxException("Expected an Insights page object")
                }
                if (items == null || null in items) {
                    throw JsonSyntaxException("Expected an items array of non-null Insights objects")
                }
                return page
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}
