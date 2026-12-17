package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Observable
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek
import java.util.concurrent.TimeUnit.SECONDS

object V2ListingRoutesHttpSpec : Spek({
    val slug = "gh/my-org/my-repo"
    val job = "123"
    val cursor = "next +/=%"
    val pageQuery = mapOf("page-token" to cursor)
    val digestQuery = mapOf("digest" to "sha256")
    val routes = listOf(
        ListingRoute("$job/artifacts") { it.getJobArtifacts(slug, job) },
        ListingRoute("$job/tests") { it.getTests(slug, job) },
        ListingRoute("checkout-key") { it.getProjectCheckoutKeys(slug) },
        ListingRoute("checkout-key", digestQuery) { it.getProjectCheckoutKeys(slug, "sha256") },
        ListingRoute("envvar") { it.getProjectEnvironmentVariables(slug) }
    )

    val serviceRoutes = routes + listOf(
        ListingRoute("checkout-key", digestQuery + pageQuery) { it.getProjectCheckoutKeys(slug, "sha256", cursor) },
        ListingRoute("envvar", pageQuery) { it.getProjectEnvironmentVariables(slug, cursor) },
        ListingRoute("$job/artifacts", pageQuery) { it.getJobArtifacts(slug, job, cursor) },
        ListingRoute("$job/tests", pageQuery) { it.getTests(slug, job, cursor) }
    )

    val clients = listOf<Triple<String, (String) -> CircleCIAPIClientV2, List<ListingRoute>>>(
        Triple("the library client", CircleCIAPIClient("test-token")::clientV2, serviceRoutes),
        Triple("the public Retrofit interface", ::createPublicRetrofitClient, routes)
    )
    clients.forEach { (name, createClient, clientRoutes) ->
        group("Listing routes through $name") {
            clientRoutes.forEach { route ->
                test("GET ${route.path} with query keys ${route.query.keys}") {
                    MockWebServer().use { server ->
                        server.start()
                        server.enqueue(MockResponse(body = """{"items":[],"next_page_token":null}"""))
                        val client = createClient(server.url("/api/v2/").toString())
                        route.call(client).test().assertComplete().assertNoErrors().assertValueCount(1)
                        val request = requireNotNull(server.takeRequest(1, SECONDS))
                        assertEquals("GET", request.method)
                        assertEquals("/api/v2/project/gh%2Fmy-org%2Fmy-repo/${route.path}", request.url.encodedPath)
                        assertEquals(
                            route.query.mapValues { listOf(it.value) },
                            request.url.queryParameterNames.associateWith(request.url::queryParameterValues)
                        )
                    }
                }
            }
        }
    }
})

private data class ListingRoute(
    val path: String,
    val query: Map<String, String> = emptyMap(),
    val call: (CircleCIAPIClientV2) -> Observable<*>
)

private fun createPublicRetrofitClient(baseUrl: String): CircleCIAPIClientV2 =
    CircleCIAPIClient("test-token").retrofitV2(baseUrl).create(CircleCIAPIClientV2::class.java)
