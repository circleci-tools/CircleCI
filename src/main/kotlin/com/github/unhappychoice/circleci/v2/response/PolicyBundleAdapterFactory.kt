package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

internal object PolicyBundleAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (type.type != bundleType) return null

        val delegate = gson.getDelegateAdapter(this, type)
        val keys = gson.getAdapter(String::class.java)
        val policies = gson.getAdapter(policyListType)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                @Suppress("UNCHECKED_CAST")
                return readBundle(reader, keys, policies) as T
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }.nullSafe()
    }

    private val policyListType = object : TypeToken<List<@JvmSuppressWildcards Policy>>() {}
    private val bundleType = TypeToken.getParameterized(Map::class.java, String::class.java, policyListType.type).type

    private fun readBundle(
        reader: JsonReader,
        keys: TypeAdapter<String>,
        policies: TypeAdapter<List<Policy>>
    ): Map<String, List<Policy>?> {
        val bundle = linkedMapOf<String, List<Policy>?>()
        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
            reader.beginArray()
            while (reader.hasNext()) {
                reader.beginArray()
                val name = keys.read(reader) ?: throw NullPointerException("key == null")
                putPolicy(bundle, name, policies.read(reader))
                reader.endArray()
            }
            reader.endArray()
        } else {
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                putPolicy(bundle, name, policies.read(reader))
            }
            reader.endObject()
        }
        return bundle
    }

    private fun putPolicy(bundle: MutableMap<String, List<Policy>?>, name: String, policies: List<Policy>?) {
        // Gson 2.13 treated a previous null value as absent during duplicate detection.
        if (bundle.put(name, policies) != null) throw JsonSyntaxException("duplicate key: $name")
    }
}
