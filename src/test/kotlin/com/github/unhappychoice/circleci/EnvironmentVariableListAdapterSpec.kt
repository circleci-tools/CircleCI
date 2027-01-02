package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.EnvironmentVariable
import com.github.unhappychoice.circleci.v2.response.EnvironmentVariableListAdapterFactory
import com.github.unhappychoice.circleci.v2.response.EnvironmentVariableListResponse
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object EnvironmentVariableListAdapterSpec : Spek({
    val gson = Gson()

    test("leaves individual environment variables to Gson") {
        assertNull(EnvironmentVariableListAdapterFactory().create(gson, TypeToken.get(EnvironmentVariable::class.java)))
    }

    test("round-trips an environment variable page with an opaque pagination token") {
        val page = EnvironmentVariableListResponse(emptyList(), " a+/b== ")
        val json = gson.toJson(page)

        assertEquals(JsonParser.parseString("""{"items":[],"next_page_token":" a+/b== "}"""), JsonParser.parseString(json))
        assertEquals(page, gson.fromJson(json, EnvironmentVariableListResponse::class.java))
    }

    test("rejects null items even when the element adapter accepts null") {
        val type = EnvironmentVariable::class.java
        val decoder = GsonBuilder().registerTypeAdapter(type, gson.getAdapter(type).nullSafe()).create()

        assertThrows(JsonSyntaxException::class.java) {
            decoder.fromJson("""{"items":[null]}""", EnvironmentVariableListResponse::class.java)
        }
    }
})
