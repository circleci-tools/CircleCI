package com.github.unhappychoice.circleci.v3.response

import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.stream.JsonReader

@JsonAdapter(ResponseAdapterFactory::class, nullSafe = false)
data class TriggerRunResponse(val data: Data) {
    data class Data @JvmOverloads constructor(val id: String, val references: References? = null) {
        @Deprecated("Retained for binary compatibility", level = DeprecationLevel.HIDDEN)
        fun copy(id: String = this.id): Data = copy(id, references)
    }

    @JsonAdapter(ResponseAdapterFactory::class)
    data class References(val project: Project)

    data class Project(val id: String)
}

internal fun TypeAdapter<TriggerRunResponse.References>.readTrigger(reader: JsonReader): TriggerRunResponse {
    val message = "Expected run data to be an object"
    var data: TriggerRunResponse.Data? = null
    reader.readObject(message) { field ->
        if (field == "data") data = readData(reader, message) else reader.skipValue()
    }
    return TriggerRunResponse(data ?: throw JsonSyntaxException(message))
}

private fun TypeAdapter<TriggerRunResponse.References>.readData(reader: JsonReader, message: String): TriggerRunResponse.Data {
    var references: TriggerRunResponse.References? = null
    val id = reader.readIdObject(message, "run") { field ->
        if (field == "references") references = read(reader) else reader.skipValue()
    }
    return TriggerRunResponse.Data(id, references)
}
