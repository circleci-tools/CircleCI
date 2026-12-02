package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StringMapAdapterFactory
import com.google.gson.GsonBuilder
import com.google.gson.ToNumberPolicy
import com.google.gson.TypeAdapter
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class PipelineParametersAdapter : TypeAdapter<Map<String, Any>>() {
    override fun read(reader: JsonReader): Map<String, Any> = gson.fromJson(reader, mapType)

    override fun write(writer: JsonWriter, value: Map<String, Any>) = gson.getAdapter(mapType).write(writer, value)

    companion object {
        private val mapType = object : TypeToken<Map<String, Any>>() {}
        private val gson = GsonBuilder()
            .setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
            .registerTypeAdapterFactory(StringMapAdapterFactory)
            .create()
    }
}
