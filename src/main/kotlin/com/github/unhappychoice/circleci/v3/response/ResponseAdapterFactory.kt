package com.github.unhappychoice.circleci.v3.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal class ResponseAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val decode: (JsonReader) -> Any = when (type.rawType) {
            TriggerRunResponse::class.java -> gson.getAdapter(TriggerRunResponse.References::class.java)::readTrigger
            TriggerRunResponse.References::class.java -> JsonReader::readTriggerReferences
            RunListResponse.RunSummary::class.java -> RunSummaryDeserializer(gson)::read
            RunListResponse.References::class.java -> gson.getAdapter(RunListResponse.Event::class.java)::readRunReferences
            ProjectListResponse.ProjectSummary::class.java ->
                gson.getAdapter(ProjectListResponse.References::class.java)::readProject
            else -> return null
        }
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            @Suppress("UNCHECKED_CAST")
            override fun read(reader: JsonReader): T = decode(reader) as T

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}

internal inline fun JsonReader.readObject(message: String, field: (String) -> Unit) {
    if (peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException(message)
    beginObject()
    while (hasNext()) field(nextName())
    endObject()
}
