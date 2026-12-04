package com.github.unhappychoice.circleci

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.lang.reflect.ParameterizedType

internal class StringMapAdapterFactory(private val checkNestedObjects: Boolean = false) : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        if (type.rawType != Map::class.java) return null
        val mapType = type.type as? ParameterizedType ?: return null
        val (keyType, valueType) = mapType.actualTypeArguments
        if (keyType != String::class.java) return null

        val delegate = gson.getDelegateAdapter(this, type)
        val keys = gson.getAdapter(String::class.java)
        val values = gson.getAdapter(TypeToken.get(valueType))
        val readValue: (JsonReader) -> Any? = if (checkNestedObjects && valueType == Any::class.java) {
            { reader -> readUntypedValue(reader, values) }
        } else {
            values::read
        }
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                @Suppress("UNCHECKED_CAST")
                return readMap(reader, keys, readValue) as T
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }.nullSafe()
    }

    private fun readMap(
        reader: JsonReader,
        keys: TypeAdapter<String>,
        readValue: (JsonReader) -> Any?
    ): Map<String, Any?> {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) return readObject(reader, readValue)

        val map = linkedMapOf<String, Any?>()
        reader.beginArray()
        while (reader.hasNext()) {
            reader.beginArray()
            putEntry(map, keys.read(reader), readValue(reader))
            reader.endArray()
        }
        reader.endArray()
        return map
    }

    private fun readObject(reader: JsonReader, readValue: (JsonReader) -> Any?): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        reader.beginObject()
        while (reader.hasNext()) {
            putEntry(map, reader.nextName(), readValue(reader))
        }
        reader.endObject()
        return map
    }

    private fun readUntypedValue(reader: JsonReader, values: TypeAdapter<*>): Any? = when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> readObject(reader) { readUntypedValue(it, values) }
        JsonToken.BEGIN_ARRAY -> {
            val items = mutableListOf<Any?>()
            reader.beginArray()
            while (reader.hasNext()) {
                items.add(readUntypedValue(reader, values))
            }
            reader.endArray()
            items
        }
        else -> values.read(reader)
    }

    private fun putEntry(map: MutableMap<String, Any?>, key: String?, value: Any?) {
        if (key == null) throw NullPointerException("key == null")
        // Gson 2.13 treated a previous null value as absent during duplicate detection.
        if (map.put(key, value) != null) throw JsonSyntaxException("duplicate key: $key")
    }
}
