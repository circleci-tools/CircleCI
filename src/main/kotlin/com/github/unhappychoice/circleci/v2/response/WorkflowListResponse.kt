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

@JsonAdapter(WorkflowListAdapterFactory::class, nullSafe = false)
data class WorkflowListResponse(
    val items: List<Workflow>,
    @SerializedName("next_page_token")
    @JsonAdapter(StrictStringAdapter::class)
    val nextPageToken: String?
)

internal class WorkflowListAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (type.rawType != WorkflowListResponse::class.java) return null
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val page = delegate.read(reader)
                if (page !is WorkflowListResponse) throw JsonSyntaxException("Expected a workflow listing object")
                val items: List<Workflow?>? = page.items
                if (items == null || null in items) {
                    throw JsonSyntaxException("Expected an items array of non-null workflows")
                }
                return page
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}
