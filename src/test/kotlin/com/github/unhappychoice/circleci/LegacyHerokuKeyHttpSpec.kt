package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets.UTF_8

@Suppress("DEPRECATION")
object LegacyHerokuKeyHttpSpec : Spek({
  val key = "dummy-key +&=%"

  fun checkEndpoint(version: String, addHerokuKey: (CircleCIAPIClient, String) -> Observable<Unit>) {
    test("$version sends the Heroku key as a form value and omits it from HTTP error diagnostics") {
      val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
      val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
      val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
      val transport = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()

      MockWebServer().use { server ->
        server.useHttps(serverTls.sslSocketFactory())
        server.start()
        server.enqueue(MockResponse(code = 403))
        val client = CircleCIAPIClient("test-token", server.url("/api/").toString(), transport)

        val error = assertThrows(HttpException::class.java) { addHerokuKey(client, key).blockingSingle() }
        assertEquals(403, error.code())

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/api/$version/user/heroku-key", recorded.target)
        assertEquals("application/x-www-form-urlencoded", recorded.headers["Content-Type"])
        val fields = requireNotNull(recorded.body).utf8().split('&').map { field ->
          val (name, value) = field.split('=', limit = 2)
          name to URLDecoder.decode(value, UTF_8)
        }
        assertEquals(listOf("apikey" to key), fields)

        val request = requireNotNull(error.response()).raw().request
        assertFalse(request.toString().contains("dummy-key"))
      }
    }
  }

  checkEndpoint("v1") { client, key -> client.client().addHerokuKey(key) }
  checkEndpoint("v1.1") { client, key -> client.client1_1().addHerokuKey(key) }
})
