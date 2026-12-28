package com.github.unhappychoice.circleci.v2.response

import com.github.unhappychoice.circleci.StrictStringAdapter
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

@JsonAdapter(PipelineListAdapterFactory::class, nullSafe = false)
data class PipelineListResponse(
    val items: List<Pipeline>,
    @JsonAdapter(StrictStringAdapter::class)
    @SerializedName("next_page_token")
    val nextPageToken: String?
)

internal class PipelineListAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val page = delegate.read(reader)
                val items: List<Pipeline?>? = (page as PipelineListResponse?)?.items
                if (items == null || null in items) {
                    throw JsonSyntaxException("Expected an array of non-null pipeline objects in items")
                }
                return page
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}
