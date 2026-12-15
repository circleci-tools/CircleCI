package com.github.unhappychoice.circleci

import com.google.gson.JsonParseException
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.InputStreamReader

internal fun <T> ByteArray.readWebhook(read: JsonReader.() -> T): T {
    val input = InputStreamReader(inputStream(), Charsets.UTF_8.newDecoder())
    return JsonReader(input).use { reader ->
        reader.strictness = Strictness.STRICT
        val result = reader.read()
        if (reader.peek() != JsonToken.END_DOCUMENT) throw invalidField("payload")
        result
    }
}

// Gson's skipValue skips raw control characters in quoted names and values even in strict mode.
internal fun ByteArray.validateWebhookStrings() {
    var quoted = false
    var escaped = false
    for (byte in this) {
        val char = byte.toInt()
        if (quoted && char in 0..31) throw invalidField("string")
        if (!escaped && char == '"'.code) quoted = !quoted
        escaped = !escaped && char == '\\'.code
    }
}

internal fun JsonReader.fields(
    vararg textKeys: String,
    readOther: (String) -> Unit = { skipValue() }
): Map<String, String?> {
    if (peek() != JsonToken.BEGIN_OBJECT) throw invalidField(path)
    beginObject()
    val values = mutableMapOf<String, String?>()
    while (hasNext()) {
        val key = nextName()
        if (key in textKeys) {
            values[key] = when {
                readNull() -> null
                peek() == JsonToken.STRING -> nextString()
                else -> throw invalidField(key)
            }
        } else {
            readOther(key)
        }
    }
    endObject()
    return values
}

internal fun JsonReader.readNull(): Boolean {
    if (peek() != JsonToken.NULL) return false
    nextNull()
    return true
}

internal fun JsonReader.readNumber(): Long {
    if (peek() != JsonToken.NUMBER) throw invalidField("number")
    return nextString().toLongOrNull() ?: throw invalidField("number")
}

internal fun Map<String, String?>.required(key: String): String =
    get(key)?.takeIf(String::isNotBlank) ?: throw invalidField(key)

internal fun invalidField(key: String) = JsonParseException("Invalid webhook field: $key")
