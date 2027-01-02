package com.github.unhappychoice.circleci

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.ToNumberPolicy
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken

internal class LosslessParametersAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> =
        gson.newBuilder().losslessParametersAdapter(type)
}

internal fun <T> GsonBuilder.losslessParametersAdapter(type: TypeToken<T>): TypeAdapter<T> =
    setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
        .registerTypeAdapterFactory(StringMapAdapterFactory(checkNestedObjects = true))
        .create()
        .getAdapter(type)
