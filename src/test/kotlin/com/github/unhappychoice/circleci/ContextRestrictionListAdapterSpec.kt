package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ContextProjectRestrictionsList
import com.github.unhappychoice.circleci.v2.response.ContextRestriction
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ContextRestrictionListAdapterSpec : Spek({
    val gson = Gson()

    test("rejects a null context restrictions page") {
        assertThrows(JsonSyntaxException::class.java) {
            gson.fromJson("null", ContextProjectRestrictionsList::class.java)
        }
    }

    test("round-trips context restrictions with a next page token") {
        val page = ContextProjectRestrictionsList(listOf(ContextRestriction(restrictionType = "project")), "cursor")
        val json = JsonParser.parseString("""{"items":[{"restriction_type":"project"}],"next_page_token":"cursor"}""")

        assertEquals(json, gson.toJsonTree(page))
        assertEquals(page, gson.fromJson(json, ContextProjectRestrictionsList::class.java))
    }
})
