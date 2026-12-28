package com.github.unhappychoice.circleci.v3.response

import com.github.unhappychoice.circleci.v3.response.RunListResponse.Attributes
import com.github.unhappychoice.circleci.v3.response.RunListResponse.References
import com.github.unhappychoice.circleci.v3.response.RunListResponse.RunSummary
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.stream.JsonReader

internal class RunSummaryDeserializer(gson: Gson) {
    private val attributesAdapter = gson.getAdapter(Attributes::class.java)
    private val referencesAdapter = gson.getAdapter(References::class.java)

    fun read(reader: JsonReader): RunSummary {
        var attributes: Attributes? = null
        var references: References? = null
        val id = reader.readIdObject("Expected a run listing entry to be an object", "run") { field ->
            when (field) {
                "attributes" -> attributes = attributesAdapter.read(reader)
                "references" -> references = referencesAdapter.read(reader)
                else -> reader.skipValue()
            }
        }
        return RunSummary(
            id, attributes ?: throw JsonSyntaxException("Expected attributes in run listing entry"), references
        )
    }
}
