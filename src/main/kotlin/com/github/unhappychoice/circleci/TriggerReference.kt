package com.github.unhappychoice.circleci

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import java.lang.reflect.Type

internal fun requireTriggerReference(branch: String?, tag: String?, optional: Boolean = false) {
    if (optional && branch == null && tag == null) return
    require((branch != null) xor (tag != null)) {
        if (optional) "Specify at most one of branch or tag" else "Specify exactly one of branch or tag"
    }
}

internal abstract class TriggerReferenceDeserializer<T>(
    private val create: (String?, String?) -> T
) : JsonDeserializer<T> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): T {
        val input = context.deserialize<Input>(json, Input::class.java)
        return create(input.branch, input.tag)
    }

    private class Input(val branch: String? = null, val tag: String? = null)
}
