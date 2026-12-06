package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Policy
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object PolicyBundleAdapterSpec : Spek({
    val type = object : TypeToken<@JvmSuppressWildcards Map<String, List<Policy>>>() {}
    val factory = StringMapAdapterFactory()
    val gson = GsonBuilder().registerTypeAdapterFactory(factory).create()
    val adapter = gson.getAdapter(type)

    test("leaves raw maps to Gson") {
        assertNull(factory.create(gson, TypeToken.get(Map::class.java)))
    }

    test("leaves maps with non-string keys to Gson") {
        val nonStringKeyType = object : TypeToken<Map<Int, String>>() {}
        assertNull(factory.create(gson, nonStringKeyType))
    }

    test("rejects null policy names in entry arrays") {
        val error = assertThrows(NullPointerException::class.java) {
            val _ = adapter.fromJson("""[[null,[]]]""")
        }

        assertEquals("key == null", error.message)
    }

    test("writes policy bundles in the default Gson map format") {
        assertEquals("""{"require-tests":[]}""", adapter.toJson(mapOf("require-tests" to emptyList())))
    }

    test("preserves typed policy bundles when nested object checks are enabled") {
        val nestedCheckingGson = GsonBuilder()
            .registerTypeAdapterFactory(StringMapAdapterFactory(checkNestedObjects = true))
            .create()
        val json = """{"require-tests":[]}"""

        assertEquals(adapter.fromJson(json), nestedCheckingGson.getAdapter(type).fromJson(json))
    }
})
