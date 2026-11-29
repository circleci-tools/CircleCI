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
    val gson = GsonBuilder().registerTypeAdapterFactory(StringMapAdapterFactory).create()
    val adapter = gson.getAdapter(type)

    test("leaves raw maps to Gson") {
        assertNull(StringMapAdapterFactory.create(gson, TypeToken.get(Map::class.java)))
    }

    test("leaves maps with non-string keys to Gson") {
        val nonStringKeyType = object : TypeToken<Map<Int, String>>() {}
        assertNull(StringMapAdapterFactory.create(gson, nonStringKeyType))
    }

    test("rejects null policy names in entry arrays") {
        val error = assertThrows(NullPointerException::class.java) {
            adapter.fromJson("""[[null,[]]]""")
        }

        assertEquals("key == null", error.message)
    }

    test("writes policy bundles in the default Gson map format") {
        assertEquals("""{"require-tests":[]}""", adapter.toJson(mapOf("require-tests" to emptyList())))
    }
})
