package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.CreateCheckoutKeyRequest
import com.github.unhappychoice.circleci.v1.response.CheckoutKey
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

@Suppress("DEPRECATION")
object LegacyCheckoutKeyHttpSpec : Spek({
  val fixture = checkNotNull(LegacyCheckoutKeyHttpSpec::class.java.getResource("json/checkout_key.json")).readText()
  val key = JsonParser.parseString(fixture).asJsonObject
  val request = CreateCheckoutKeyRequest(type = "deploy-key", preferred = true)

  fun checkKeys(
    version: String,
    create: (CircleCIAPIClient) -> Observable<CheckoutKey>,
    lookup: (CircleCIAPIClient) -> Observable<CheckoutKey>,
    list: (CircleCIAPIClient) -> Observable<List<CheckoutKey>>
  ) {
    group(version) {
      key.keySet().forEach { field ->
        test("lookup rejects missing $field") {
          val body = key.deepCopy().apply { remove(field) }
          withKeyResponse(body.toString()) { lookup(it).test().assertFailure(JsonSyntaxException::class.java) }
        }

        test("creation rejects null $field") {
          val body = key.deepCopy().apply { add(field, JsonNull.INSTANCE) }
          withKeyResponse(body.toString()) { create(it).test().assertFailure(JsonSyntaxException::class.java) }
        }
      }

      listOf("\"false\"", "0").forEach { value ->
        test("lookup rejects preferred set to $value") {
          val body = key.deepCopy().apply { add("preferred", JsonParser.parseString(value)) }
          withKeyResponse(body.toString()) { lookup(it).test().assertFailure(JsonSyntaxException::class.java) }
        }
      }

      test("lookup rejects a numeric fingerprint") {
        val body = key.deepCopy().apply { addProperty("fingerprint", 123) }
        withKeyResponse(body.toString()) { lookup(it).test().assertFailure(JsonSyntaxException::class.java) }
      }

      listOf("null", "{}").forEach { entry ->
        test("listing rejects $entry after a valid key") {
          withKeyResponse("[$key,$entry]") { list(it).test().assertFailure(JsonSyntaxException::class.java) }
        }
      }

      test("listing preserves both preferences and timestamp aliases") {
        val other = key.deepCopy().apply {
          remove("time")
          addProperty("created_at", "2024-07-10T12:00:00Z")
          addProperty("preferred", false)
        }
        withKeyResponse("[$key,$other]") { client ->
          val keys = list(client).blockingSingle()
          assertEquals(listOf(true, false), keys.map { it.preferred })
          assertEquals(listOf("2024-07-11T12:00:00Z", "2024-07-10T12:00:00Z"), keys.map { it.created_at })
        }
      }
    }
  }

  checkKeys(
    "V1",
    { it.client().createCheckoutKey("owner", "repo", request) },
    { it.client().getCheckoutKey("owner", "repo", "fingerprint") },
    { it.client().getCheckoutKeys("owner", "repo") }
  )
  checkKeys(
    "V1.1",
    { it.client1_1().createCheckoutKey("github", "owner", "repo", request) },
    { it.client1_1().getCheckoutKey("github", "owner", "repo", "fingerprint") },
    { it.client1_1().getCheckoutKeys("github", "owner", "repo") }
  )
})

private fun withKeyResponse(body: String, test: (CircleCIAPIClient) -> Unit) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = body))
    test(CircleCIAPIClient("test-token", server.url("/api/").toString()))
  }
}
