package com.github.unhappychoice.circleci.v3.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class ListResponseAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val response = delegate.read(reader)
                when (response) {
                    is ProjectListResponse -> validate(response.data, response.page)
                    is RunListResponse -> validate(response.data, response.page)
                }
                return response
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(data: List<*>?, page: Any?) {
        if (data == null) throw JsonSyntaxException("Expected a non-null data array in V3 listing response")
        if (page == null) throw JsonSyntaxException("Expected a non-null page object in V3 listing response")
    }
}
