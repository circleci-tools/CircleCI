package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import com.github.unhappychoice.circleci.v1.response.Project
import com.github.unhappychoice.circleci.v1.response.User
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import org.spekframework.spek2.dsl.GroupBody
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import retrofit2.converter.gson.GsonConverterFactory

@Suppress("DEPRECATION")
object LegacyRequestsHttpSpec : Spek({
  fun <T : LegacyRequests> GroupBody.checkRoutes(
    version: String,
    createClient: (MockWebServer) -> T,
    defaultBuilds: (T) -> Observable<List<Build>>,
    explicitBuilds: (T) -> Observable<List<Build>>
  ) {
    test("GET me has no query parameters") {
      val fixture = checkNotNull(User::class.java.getResource("/com/github/unhappychoice/circleci/json/me.json"))
      assertLegacyGet(createClient, version, "me", fixture.readText()) { assertEquals("test", it.getMe().blockingSingle().login) }
    }

    test("GET projects has no query parameters") {
      assertLegacyGet(createClient, version, "projects", "[]") { assertEquals(emptyList<Project>(), it.getProjects().blockingSingle()) }
    }

    test("GET recent-builds sends the default offset and limit") {
      assertLegacyGet(createClient, version, "recent-builds", "[]", mapOf("offset" to "0", "limit" to "20")) {
        assertEquals(emptyList<Build>(), defaultBuilds(it).blockingSingle())
      }
    }

    test("GET recent-builds sends the explicit offset and limit") {
      assertLegacyGet(createClient, version, "recent-builds", "[]", mapOf("offset" to "12", "limit" to "30")) {
        assertEquals(emptyList<Build>(), explicitBuilds(it).blockingSingle())
      }
    }
  }

  fun <T : LegacyRequests> checkVersion(
    version: String,
    service: Class<T>,
    fromFactory: (CircleCIAPIClient) -> T,
    defaultBuilds: (T) -> Observable<List<Build>>,
    explicitBuilds: (T) -> Observable<List<Build>>
  ) {
    group(version) {
      group("factory client") {
        val createClient = { server: MockWebServer ->
          fromFactory(CircleCIAPIClient("test-token", server.url("/api/").toString()))
        }
        checkRoutes(version, createClient, defaultBuilds, explicitBuilds)
        test("GET me decodes all required user fields and project settings") {
          val projects = mapOf("example" to mapOf("on_dashboard" to true))
          val expected = User("avatar", "octocat", "Octocat", projects, "octocat@example.com", "pusher-1")
          val body = legacyUserJson("""{"example":{"on_dashboard":true}}""")
          assertLegacyGet(createClient, version, "me", body) { it.getMe().test().assertResult(expected) }
        }
        checkInvalidUsers(version, createClient)
      }
      group("direct Retrofit client") {
        val createClient = { server: MockWebServer -> legacyRetrofit(server, version).create(service) }
        checkRoutes(version, createClient, defaultBuilds, explicitBuilds)
      }
    }
  }

  checkVersion("v1", CircleCIAPIClientV1::class.java, { it.client() }, { it.getRecentBuilds() }) {
    it.getRecentBuilds(offset = 12, limit = 30)
  }
  checkVersion("v1.1", CircleCIAPIClientV1_1::class.java, { it.client1_1() }, { it.getRecentBuilds() }) {
    it.getRecentBuilds(offset = 12, limit = 30)
  }

  group("compiled Kotlin callers") {
    checkDefaultBridges("v1", CircleCIAPIClientV1::class.java)
    checkDefaultBridges("v1.1", CircleCIAPIClientV1_1::class.java)
  }
})

internal fun legacyUserJson(projects: String = "{}") = """
  {"avatar_url":"avatar","login":"octocat","name":"Octocat","projects":$projects,
   "selected_email":"octocat@example.com","pusher_id":"pusher-1"}
""".trimIndent()

private fun GroupBody.checkInvalidUsers(version: String, createClient: (MockWebServer) -> LegacyRequests) {
  fun reject(description: String, body: String) {
    test("GET me rejects $description without emitting a user") {
      assertLegacyGet(createClient, version, "me", body) {
        it.getMe().test().assertFailure(JsonSyntaxException::class.java)
      }
    }
  }

  val user = JsonParser.parseString(legacyUserJson()).asJsonObject
  user.keySet().forEach { field ->
    reject("missing $field", user.deepCopy().apply { remove(field) }.toString())
    reject("null $field", user.deepCopy().apply { add(field, null) }.toString())
  }
  reject("a null response", "null")
  reject("a null project", legacyUserJson("""{"example":null}"""))
  reject("a null project setting", legacyUserJson("""{"example":{"build_num":null}}"""))
}

private fun GroupBody.checkDefaultBridges(version: String, service: Class<out LegacyRequests>) {
  val owners = listOf(service, Class.forName("${service.name}\$DefaultImpls"))
  owners.forEach { owner ->
    test("${owner.simpleName} retains the $version recent-builds default bridge") {
      val bridge = owner.getMethod(
        "getRecentBuilds\$default", service, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType, Any::class.java
      )
      val createClient = { server: MockWebServer -> legacyRetrofit(server, version).create(service) }
      assertLegacyGet(createClient, version, "recent-builds", "[]", mapOf("offset" to "0", "limit" to "30")) {
        val response = bridge.invoke(null, it, 99, 30, 1, null) as Observable<*>
        assertEquals(emptyList<Build>(), response.blockingSingle())
      }
    }
  }
}

private fun legacyRetrofit(server: MockWebServer, version: String): Retrofit = Retrofit.Builder()
  .baseUrl(server.url("/api/$version/"))
  .addConverterFactory(GsonConverterFactory.create())
  .addCallAdapterFactory(RxJava3CallAdapterFactory.createSynchronous())
  .build()

private fun <T : LegacyRequests> assertLegacyGet(
  createClient: (MockWebServer) -> T,
  version: String,
  route: String,
  body: String,
  query: Map<String, String> = emptyMap(),
  call: (T) -> Unit
) {
  MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = body))
    call(createClient(server))

    assertEquals(1, server.requestCount)
    val request = server.takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/api/$version/$route", request.url.encodedPath)
    assertEquals(query.keys, request.url.queryParameterNames)
    query.forEach { (name, value) -> assertEquals(listOf(value), request.url.queryParameterValues(name)) }
  }
}
