package com.github.unhappychoice.circleci.v2.request

import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class ScalarRequestAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T = validatedCopy(delegate.read(reader))

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> validatedCopy(value: T): T = when (value) {
        is PatchClaimsRequest -> value.copy()
        is CreateUsageExportRequest -> value.copy(
            startDate = requireNotNull(value.startDate) { "start is required." },
            endDate = requireNotNull(value.endDate) { "end is required." }
        )
        is CreatePipelineDefinitionRequest.ConfigSource -> value.copy(
            provider = requireNotNull(value.provider) { "provider is required." },
            filePath = requireNotNull(value.filePath) { "file_path is required." }
        )
        is CreateOrganizationRequest -> value.copy(
            name = requireNotNull(value.name) { "name is required." },
            vcsType = requireNotNull(value.vcsType) { "vcs_type is required." }
        )
        is CreateURLOrbAllowListEntryRequest -> value.copy(
            name = requireNotNull(value.name) { "name is required." },
            prefix = requireNotNull(value.prefix) { "prefix is required." },
            auth = requireNotNull(value.auth) { "auth is required." }
        )
        is CreateTriggerRequest.EventSource.Schedule -> value.copy()
        is UpdateTriggerRequest -> value.copy()
        else -> error("Unsupported request type")
    } as T
}
