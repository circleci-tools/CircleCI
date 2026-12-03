package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import retrofit2.Invocation
import java.net.URLDecoder
import java.util.concurrent.TimeUnit.SECONDS

@Suppress("DEPRECATION")
object LegacyHerokuKeyHttpSpec : Spek({
  val key = "dummy-key +&=%日本語"
  val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
  val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
  val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
  val transport = OkHttpClient.Builder()
    .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
    .build()

  fun checkEndpoint(version: String, addHerokuKey: (CircleCIAPIClient, String) -> Observable<Unit>) {
    listOf(false, true).forEach { asynchronous ->
      val mode = if (asynchronous) "asynchronous" else "synchronous"
      val path = "/api/$version/user/heroku-key"
      test("POST $path preserves the form value and redacts HTTP 403 diagnostics in $mode mode") {
        MockWebServer().use { server ->
          server.useHttps(serverTls.sslSocketFactory())
          server.start()
          server.enqueue(MockResponse(code = 403))
          val url = server.url("/api/").toString()
          val client = if (asynchronous) CircleCIAPIClient.async("test-token", url, transport)
          else CircleCIAPIClient("test-token", url, transport)

          addHerokuKey(client, key).test().awaitDone(5, SECONDS).assertError { error ->
            if (error !is HttpException || error.code() != 403) return@assertError false
            val request = requireNotNull(error.response()).raw().request
            assertNull(request.tag(Invocation::class.java))
            assertFalse(request.toString().contains("dummy-key"))
            true
          }

          val recordedRequest = checkNotNull(server.takeRequest(5, SECONDS))
          assertEquals("POST", recordedRequest.method)
          assertEquals(path, recordedRequest.target)
          assertEquals("application/x-www-form-urlencoded", recordedRequest.headers["Content-Type"])
          val form = requireNotNull(recordedRequest.body).utf8()
          assertEquals("apikey", form.substringBefore('='))
          assertFalse(form.contains('&'))
          assertEquals(key, URLDecoder.decode(form.substringAfter('='), Charsets.UTF_8))
        }
      }
    }
  }

  checkEndpoint("v1") { client, apiKey -> client.client().addHerokuKey(apiKey) }
  checkEndpoint("v1.1") { client, apiKey -> client.client1_1().addHerokuKey(apiKey) }

  test("leaves requests without a Retrofit invocation tag unchanged") {
    val baseUrl = "https://localhost/api/v1/"
    val client = CircleCIAPIClient("test-token", baseUrl, transport)
    val request = Request.Builder().url("${baseUrl}me").build()

    val call = client.retrofitV1(baseUrl).callFactory().newCall(request)

    assertSame(request, call.request())
  }
})
