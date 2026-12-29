package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class UsageExportAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val value = delegate.read(reader) ?: throw JsonParseException("Expected a non-null usage export job")
                when (value) {
                    is UsageExportJob -> {
                        validate(value.id, value.state, value.downloadUrls)
                        required("start", value.start)
                        required("end", value.end)
                    }
                    is GetUsageExportJobStatus -> validate(value.id, value.state, value.downloadUrls)
                }
                return value
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(id: String?, state: String?, urls: List<String?>?) {
        required("usage_export_job_id", id)
        required("state", state)
        required("download_urls", urls).forEachIndexed { index, url ->
            required("download_urls[$index]", url)
        }
    }

    private fun <T : Any> required(field: String, value: T?): T =
        value ?: throw JsonParseException("Expected a non-null usage export field: $field")
}
