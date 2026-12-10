package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateContextRequest
import com.github.unhappychoice.circleci.v2.request.CreateContextRequest.Owner
import com.google.gson.JsonParser
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object CreateContextHttpSpec : Spek({
    val ownerId = "497f6eca-6276-4993-bfeb-53cbbbba6f08"
    val slug = "gh/example"
    val response = """{"id":"context-id","name":"example","created_at":"2025-01-02T03:04:05.042Z"}"""

    mapOf(
        "organization ID" to (Owner(id = ownerId, type = "organization") to """{"id":"$ownerId","type":"organization"}"""),
        "organization slug" to (Owner(slug = slug) to """{"slug":"$slug"}"""),
        "account ID" to (Owner(id = ownerId, type = "account") to """{"id":"$ownerId","type":"account"}""")
    ).forEach { (variant, case) ->
        val (owner, ownerJson) = case
        test("creates a context using $variant") {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = response))
                val client = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()

                val context = client.createContext(CreateContextRequest(name = "example", owner = owner)).blockingSingle()

                assertEquals("context-id", context.id)
                val request = checkNotNull(server.takeRequest(1, SECONDS))
                assertEquals("POST", request.method)
                assertEquals("/api/v2/context", request.target)
                assertEquals(
                    JsonParser.parseString("""{"name":"example","owner":$ownerJson}"""),
                    JsonParser.parseString(checkNotNull(request.body).utf8())
                )
            }
        }
    }

    test("rejects a context owner without an identifier at construction") {
        assertThrows(IllegalArgumentException::class.java) { Owner() }
    }

    test("rejects a context owner with both identifiers at construction") {
        assertThrows(IllegalArgumentException::class.java) { Owner(id = ownerId, slug = slug) }
    }

    test("rejects a slug-based account owner at construction") {
        assertThrows(IllegalArgumentException::class.java) { Owner(slug = slug, type = "account") }
    }
})
