package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateOrganizationRequest
import com.github.unhappychoice.circleci.v2.request.CreatePipelineDefinitionRequest
import com.github.unhappychoice.circleci.v2.request.CreatePipelineDefinitionRequest.CheckoutSource
import com.github.unhappychoice.circleci.v2.request.CreatePipelineDefinitionRequest.ConfigSource
import com.github.unhappychoice.circleci.v2.request.CreateTriggerRequest.EventSource.Schedule
import com.github.unhappychoice.circleci.v2.request.CreateURLOrbAllowListEntryRequest
import com.github.unhappychoice.circleci.v2.request.CreateUsageExportRequest
import com.github.unhappychoice.circleci.v2.request.PatchClaimsRequest
import com.github.unhappychoice.circleci.v2.request.PipelineDefinitionRepository
import com.github.unhappychoice.circleci.v2.request.ScalarRequestAdapterFactory
import com.github.unhappychoice.circleci.v2.request.UpdateTriggerRequest
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ScalarRequestDecodingSpec : Spek({
    test("rejects an unsupported type bound to the scalar request adapter") {
        val adapter = ScalarRequestAdapterFactory().create(Gson(), TypeToken.get(PipelineDefinitionRepository::class.java))
        val error = assertThrows(IllegalStateException::class.java) {
            adapter.fromJson("""{"external_id":"repo-id"}""")
        }
        assertEquals("Unsupported request type", error.message)
    }

    listOf("1hour", "1w2d3h4m5s6ms7ms8ms").forEach { ttl ->
        test("rejects TTL '$ttl' during construction and decoding") {
            assertRejected<PatchClaimsRequest>("""{"ttl":"$ttl"}""") { PatchClaimsRequest(ttl = ttl) }
        }
    }

    test("round-trips audience-only updates and compound TTLs") {
        assertRoundTrip("""{"audience":["example"]}""", PatchClaimsRequest(listOf("example")))
        assertRoundTrip("""{"ttl":"1h30m"}""", PatchClaimsRequest(ttl = "1h30m"))
    }

    val start = "2026-10-01T00:00:00Z"
    listOf("2026-10-02", "2026-09-30T23:59:59Z", "2026-11-01T01:00:00.001+01:00").forEach { end ->
        test("rejects export end '$end' during construction and decoding") {
            assertRejected<CreateUsageExportRequest>("""{"start":"$start","end":"$end"}""") {
                CreateUsageExportRequest(start, end)
            }
        }
    }

    test("round-trips an exactly 31-day export with shared organizations") {
        val end = "2026-11-01T01:00:00+01:00"
        assertRoundTrip(
            """{"start":"$start","end":"$end","shared_org_ids":["org"]}""",
            CreateUsageExportRequest(start, end, listOf("org"))
        )
    }

    test("rejects missing or null export timestamps") {
        listOf("""{"end":"$start"}""", """{"start":"$start","end":null}""").forEach { json ->
            assertThrows(IllegalArgumentException::class.java) {
                Gson().fromJson(json, CreateUsageExportRequest::class.java)
            }
        }
    }

    test("rejects unsupported organization VCS types during construction and decoding") {
        assertRejected<CreateOrganizationRequest>("""{"name":"org","vcs_type":"unknown"}""") {
            CreateOrganizationRequest("org", "unknown")
        }
    }

    val prefix = "https://example.com/"
    test("rejects unsupported URL orb authentication during construction and decoding") {
        assertRejected<CreateURLOrbAllowListEntryRequest>("""{"name":"orb","prefix":"$prefix","auth":"unknown"}""") {
            CreateURLOrbAllowListEntryRequest("orb", prefix, "unknown")
        }
    }

    test("rejects unsupported trigger presets during construction and decoding") {
        assertRejected<UpdateTriggerRequest>("""{"event_preset":"unknown"}""") {
            UpdateTriggerRequest(eventPreset = "unknown")
        }
    }

    test("rejects unsupported schedule actors during construction and trigger update decoding") {
        assertRejected<UpdateTriggerRequest>("""{"event_source":{"schedule":{"attribution_actor":"unknown"}}}""") {
            UpdateTriggerRequest(eventSource = UpdateTriggerRequest.EventSource(schedule = Schedule(attributionActor = "unknown")))
        }
    }

    test("rejects missing or null required organization fields") {
        listOf("""{"vcs_type":"github"}""", """{"name":"org","vcs_type":null}""").forEach { json ->
            assertThrows(IllegalArgumentException::class.java) { Gson().fromJson(json, CreateOrganizationRequest::class.java) }
        }
    }

    test("rejects missing or null required URL orb fields") {
        listOf(
            """{"prefix":"$prefix","auth":"none"}""",
            """{"name":"orb","auth":"none"}""",
            """{"name":"orb","prefix":"$prefix","auth":null}"""
        ).forEach { json ->
            assertThrows(IllegalArgumentException::class.java) {
                Gson().fromJson(json, CreateURLOrbAllowListEntryRequest::class.java)
            }
        }
    }

    test("round-trips organization and URL orb requests") {
        assertRoundTrip("""{"name":"org","vcs_type":"github"}""", CreateOrganizationRequest("org", "github"))
        assertRoundTrip(
            """{"name":"orb","prefix":"$prefix","auth":"none"}""",
            CreateURLOrbAllowListEntryRequest("orb", prefix, "none")
        )
    }

    test("round-trips partial trigger updates with and without a preset") {
        assertRoundTrip("""{"event_preset":"only-tags"}""", UpdateTriggerRequest(eventPreset = "only-tags"))
        assertRoundTrip(
            """{"disabled":false,"parameters":{"marker":null}}""",
            UpdateTriggerRequest(disabled = false, parameters = mapOf("marker" to null))
        )
    }

    val repo = PipelineDefinitionRepository("repo-id")
    val path = ".circleci/config.yml"
    val checkout = CheckoutSource("github_app", repo)
    fun definition(source: String) = """
        {"name":"build","config_source":$source,"description":"CI",
         "checkout_source":{"provider":"github_app","repo":{"external_id":"repo-id"}}}
    """

    test("rejects config sources missing the provider or file path") {
        listOf("""{"file_path":"$path"}""", """{"provider":"circleci"}""").forEach { json ->
            assertThrows(IllegalArgumentException::class.java) { Gson().fromJson(json, ConfigSource::class.java) }
        }
    }

    listOf("github_app", "github_server", "circleci").forEach { provider ->
        val fields = """"provider":"$provider","file_path":"$path""""
        val withRepo = """{$fields,"repo":{"external_id":"repo-id"}}"""
        val withoutRepo = "{$fields}"
        val needsRepo = provider != "circleci"

        test("rejects an incompatible nested $provider repository during construction and decoding") {
            assertRejected<CreatePipelineDefinitionRequest>(definition(if (needsRepo) withoutRepo else withRepo)) {
                ConfigSource(provider, path, if (needsRepo) null else repo)
            }
        }

        test("round-trips a pipeline definition with a $provider config source") {
            val source = ConfigSource(provider, path, if (needsRepo) repo else null)
            assertRoundTrip(
                definition(if (needsRepo) withRepo else withoutRepo),
                CreatePipelineDefinitionRequest("build", source, checkout, "CI")
            )
        }
    }
})

private inline fun <reified T> assertRejected(json: String, noinline construct: () -> Unit) {
    val direct = assertThrows(IllegalArgumentException::class.java) { construct() }
    val decoded = assertThrows(IllegalArgumentException::class.java) { Gson().fromJson(json, T::class.java) }
    assertEquals(direct.message, decoded.message)
}

private inline fun <reified T> assertRoundTrip(json: String, expected: T) {
    val gson = Gson()
    val decoded = gson.fromJson(json, T::class.java)
    assertEquals(expected, decoded)
    assertEquals(JsonParser.parseString(json), gson.toJsonTree(decoded))
}
