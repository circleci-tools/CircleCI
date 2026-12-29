package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

data class TestsResponse(
    val items: List<Test>,
    @SerializedName("next_page_token") val nextPageToken: String?
) {
    @JsonAdapter(JobTestAdapterFactory::class, nullSafe = false)
    data class Test(
        val message: String?,
        val source: String,
        @SerializedName("run_time") val runTime: Double,
        val file: String,
        val result: String,
        val name: String,
        val classname: String
    )
}

internal class JobTestAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (type.rawType != TestsResponse.Test::class.java) return null
        val delegate = gson.getDelegateAdapter(this, type)
        val messageAdapter = gson.getAdapter(String::class.java)
        return object : TypeAdapter<T>() {
            @Suppress("UNCHECKED_CAST")
            override fun read(reader: JsonReader): T = reader.readJobTest(messageAdapter) as T

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun JsonReader.readJobTest(messageAdapter: TypeAdapter<String>): TestsResponse.Test {
        if (peek() != JsonToken.BEGIN_OBJECT) throw JsonSyntaxException("Expected a job test object")
        var message: String? = null
        var source: String? = null
        var runTime: Double? = null
        var file: String? = null
        var result: String? = null
        var name: String? = null
        var classname: String? = null

        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "message" -> message = messageAdapter.read(this)
                "source" -> source = readStringOrNull()
                "run_time" -> runTime = readRunTimeOrNull()
                "file" -> file = readStringOrNull()
                "result" -> result = readStringOrNull()
                "name" -> name = readStringOrNull()
                "classname" -> classname = readStringOrNull()
                else -> skipValue()
            }
        }
        endObject()

        return TestsResponse.Test(
            message = message,
            source = source.required("source"),
            runTime = runTime ?: throw JsonSyntaxException("Expected a numeric run_time in job test"),
            file = file.required("file"),
            result = result.required("result"),
            name = name.required("name"),
            classname = classname.required("classname")
        )
    }

    private fun JsonReader.readRunTimeOrNull(): Double? {
        if (peek() == JsonToken.NUMBER) return nextDouble()
        skipValue()
        return null
    }

    private fun String?.required(field: String): String =
        this ?: throw JsonSyntaxException("Expected a string $field in job test")
}
