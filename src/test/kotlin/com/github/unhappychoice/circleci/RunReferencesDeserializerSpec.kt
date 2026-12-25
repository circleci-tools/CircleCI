package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunReferencesDeserializer
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.google.gson.GsonBuilder
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object RunReferencesDeserializerSpec : Spek({
    test("rejects deserialization into run detail references") {
        val gson = GsonBuilder()
            .registerTypeAdapter(RunResponse.References::class.java, RunReferencesDeserializer())
            .create()

        assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("""{"project":{"id":"project-id"}}""", RunResponse.References::class.java)
        }
    }
})
