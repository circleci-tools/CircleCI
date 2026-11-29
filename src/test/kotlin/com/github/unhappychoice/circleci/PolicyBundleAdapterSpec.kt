package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Policy
import com.github.unhappychoice.circleci.v2.response.PolicyBundleAdapterFactory
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object PolicyBundleAdapterSpec : Spek({
    val type = object : TypeToken<@JvmSuppressWildcards Map<String, List<Policy>>>() {}
    val gson = GsonBuilder().registerTypeAdapterFactory(PolicyBundleAdapterFactory).create()
    val adapter = gson.getAdapter(type)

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
