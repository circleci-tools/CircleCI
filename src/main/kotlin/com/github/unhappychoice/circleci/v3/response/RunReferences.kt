package com.github.unhappychoice.circleci.v3.response

import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken

internal fun JsonReader.readTriggerReferences(): TriggerRunResponse.References =
    TriggerRunResponse.References(TriggerRunResponse.Project(readProjectId()))

internal fun TypeAdapter<RunListResponse.Event>.readRunReferences(reader: JsonReader): RunListResponse.References {
    var event: RunListResponse.Event? = null
    val id = reader.readProjectId { event = read(reader) }
    return RunListResponse.References(event, RunListResponse.Project(id))
}

private fun JsonReader.readProjectId(readEvent: () -> Unit = { skipValue() }): String {
    val message = "Expected a project object in run references"
    var id: String? = null
    readObject("Expected run references to be an object") { field ->
        when (field) {
            "project" -> id = readIdObject(message, "project")
            "event" -> readEvent()
            else -> skipValue()
        }
    }
    return id ?: throw JsonSyntaxException(message)
}

internal fun JsonReader.readIdObject(message: String, kind: String, other: (String) -> Unit = { skipValue() }): String {
    var id: String? = null
    readObject(message) { field ->
        when {
            field != "id" -> other(field)
            peek() == JsonToken.STRING -> id = nextString()
            else -> throw JsonSyntaxException("Expected a nonblank string $kind ID")
        }
    }
    return id?.takeIf { it.isNotBlank() } ?: throw JsonSyntaxException("Expected a nonblank string $kind ID")
}
