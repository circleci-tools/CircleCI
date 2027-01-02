package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.time.Instant
import java.util.TimeZone

object CircleCIAPIClientV1TimestampSpec : Spek({
  listOf("UTC", "Asia/Tokyo").forEach { zoneId ->
    test("decodes fractional build and action timestamps with JVM default zone $zoneId") {
      withDefaultZone(zoneId) {
        MockWebServer().use { server ->
          server.start()
          repeat(2) { server.enqueue(MockResponse(body = fractionalBuild)) }
          val api = CircleCIAPIClient("test-token", server.url("/api/").toString())
          assertLegacyTimestamps(api)
        }
      }
    }

    test("decodes the build queue timestamp as UTC with JVM default zone $zoneId") {
      withDefaultZone(zoneId) {
        val retrofit = CircleCIAPIClient("test-token").retrofitV1("https://circleci.com/api/v1/")
        val converter = retrofit.responseBodyConverter<Build>(Build::class.java, emptyArray())
        val json = checkNotNull(Build::class.java.getResource("/com/github/unhappychoice/circleci/json/build.json")).readText()
        val build = json.toResponseBody().use { converter.convert(it) }

        val expected = Instant.parse("2016-06-06T15:41:22.237Z")
        val mockV1Build = MockCircleCIAPIClientV1().getBuild("user", "project", 1).blockingSingle()
        val mockV1_1Build = MockCircleCIAPIClientV1_1().getBuild("github", "user", "project", 1).blockingSingle()

        assertEquals(expected, build?.queuedAt?.toInstant(), "Production converter")
        assertEquals(expected, mockV1Build.queuedAt?.toInstant(), "V1 test double")
        assertEquals(expected, mockV1_1Build.queuedAt?.toInstant(), "V1.1 test double")
      }
    }
  }
})

@Suppress("DEPRECATION")
private fun assertLegacyTimestamps(api: CircleCIAPIClient) {
  listOf(
    api.client().getBuild("user", "project", 1).blockingSingle(),
    api.client1_1().getBuild("github", "user", "project", 1).blockingSingle()
  ).forEach { build ->
    val action = checkNotNull(build.steps).single().actions.single()
    assertEquals(Instant.parse("2016-06-06T15:41:22.100Z"), build.queuedAt?.toInstant())
    assertEquals(Instant.parse("2016-06-06T15:41:22.120Z"), build.startTime?.toInstant())
    assertEquals(Instant.parse("2016-06-06T15:41:22.123Z"), action.startTime?.toInstant())
    assertEquals(Instant.parse("2016-06-06T15:41:23.123Z"), action.endTime?.toInstant())
  }
}

private fun withDefaultZone(zoneId: String, block: () -> Unit) {
  val originalZone = TimeZone.getDefault()
  try {
    TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
    block()
  } finally {
    TimeZone.setDefault(originalZone)
  }
}

private const val fractionalBuild = """
  {
    "queued_at": "2016-06-06T15:41:22.1Z",
    "start_time": "2016-06-06T21:11:22.12+05:30",
    "steps": [{"name": "test", "actions": [{
      "start_time": "2016-06-06T15:41:22.123Z",
      "end_time": "2016-06-06T11:41:23.123456-04:00"
    }]}]
  }
"""
