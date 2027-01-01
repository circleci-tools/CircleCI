package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.requireTriggerReference
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class TriggerRequestAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T = delegate.read(reader).also { request ->
                when (request) {
                    is CreateTriggerRequest -> request.requireValidTrigger()
                    is CreateTriggerRequest.EventSource -> request.requireValidSource()
                    is CreateTriggerRequest.EventSource.Schedule -> request.requireValidAttributionActor()
                    is TriggerNewPipelineRequest -> requireTriggerReference(request.branch, request.tag, optional = true)
                    is TriggerPipelineRunRequest -> request.requireMatchingReferences()
                }
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}
