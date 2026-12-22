package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.PatchClaimsRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object PatchClaimsRequestSpec : Spek({
    listOf("500ms", "1h30m", "1w2d3h4m5s6ms7ms").forEach { ttl ->
        test("accepts OIDC claim TTL '$ttl'") {
            assertEquals(ttl, PatchClaimsRequest(ttl = ttl).ttl)
        }
    }

    listOf("", "1hour", "-1h", "30", "1.5h", "1h 30m", "1h30", "1H").forEach { ttl ->
        test("rejects malformed OIDC claim TTL '$ttl'") {
            assertThrows(IllegalArgumentException::class.java) { PatchClaimsRequest(ttl = ttl) }
        }
    }

    test("rejects an OIDC claim TTL with eight components") {
        assertThrows(IllegalArgumentException::class.java) { PatchClaimsRequest(ttl = "1w2d3h4m5s6ms7ms8ms") }
    }
})
