package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.HttpException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object CircleCIServerSpec : Spek({
    val token = "server-token"
    val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    val transport = OkHttpClient.Builder()
        .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
        .build()

    test("constructs both public V2 clients for an HTTPS origin with an optional port or trailing slash") {
        CircleCIAPIClient.server(token, "https://ci.example.com")
        CircleCIAPIClient.serverAsync(token, "https://ci.example.com:8443/")
    }

    test("rejects slug-only context listings in both Server factories before subscription") {
        val url = "https://ci.example.com"
        listOf(CircleCIAPIClient.server(token, url), CircleCIAPIClient.serverAsync(token, url)).forEach { client ->
            assertThrows(IllegalArgumentException::class.java) {
                client.listContexts(null, "gh/example", "organization")
            }
        }
    }

    test("shares synchronous workflow poll slots across subscribeOn and skips expired and disposed waits") {
        MockWebServer().use { origin ->
            val releaseFirst = CountDownLatch(1)
            val releaseOthers = CountDownLatch(1)
            val heldIds = List(SYNCHRONOUS_POLL_LIMIT) { "held-$it" }
            origin.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val id = request.target.substringAfterLast('/')
                    when (id) {
                        heldIds.first() -> releaseFirst.await(15, SECONDS)
                        in heldIds -> releaseOthers.await(15, SECONDS)
                    }
                    return MockResponse(body = """{"id":"$id","status":"success"}""")
                }
            }
            origin.useHttps(serverTls.sslSocketFactory())
            origin.start()
            val url = origin.url("/").toString()
            val client = CircleCIAPIClient.server(token, url, asynchronous = false, transport = transport)
            val delegate = CircleCIAPIClient.server(token, url, asynchronous = false, transport = transport)
            val subscriptions = CountDownLatch(3)
            val decorated = object : CircleCIAPIClientV2 by delegate {
                override fun getWorkflowById(workflowId: String) =
                    delegate.getWorkflowById(workflowId)
                        .doOnSubscribe { subscriptions.countDown() }
                        .subscribeOn(Schedulers.io())
            }
            val asyncTransport = transport.newBuilder().dispatcher(okhttp3.Dispatcher()).build()
            val asyncClient = CircleCIAPIClient.server(token, url, asynchronous = true, transport = asyncTransport)
            val held = heldIds.map { client.waitForWorkflow(it, 1.minutes, 1.minutes).test() }
            try {
                assertEquals(
                    heldIds.map { "/api/v2/workflow/$it" }.toSet(),
                    heldIds.map { origin.takeRequest(5, SECONDS)?.target }.toSet()
                )
                val timers = TestScheduler()
                val clock = TestScheduler()
                val requests = Schedulers.trampoline()
                val expired = decorated.waitForWorkflow(
                    "expired", 1.minutes, 1.seconds, requests, timers, nanoTime = { clock.now(NANOSECONDS) }
                ).test()
                val disposed = decorated.waitForWorkflow("disposed", 1.minutes, 1.minutes, requests, timers).test()
                val next = decorated.waitForWorkflow("next", 1.minutes, 1.minutes, requests, timers).test()
                try {
                    assertTrue(subscriptions.await(5, SECONDS))
                    assertNull(origin.takeRequest(200, MILLISECONDS))
                    clock.advanceTimeBy(1, SECONDS)
                    disposed.dispose()

                    asyncClient.waitForWorkflow("async", 1.minutes, 5.seconds).test()
                        .awaitDone(5, SECONDS).assertComplete().assertValue { it.id == "async" }
                    assertEquals("/api/v2/workflow/async", origin.takeRequest(5, SECONDS)?.target)

                    releaseFirst.countDown()
                    assertEquals("/api/v2/workflow/next", origin.takeRequest(5, SECONDS)?.target)
                    next.awaitDone(5, SECONDS).assertComplete().assertValue { it.id == "next" }
                    expired.assertEmpty()
                    timers.advanceTimeBy(1, SECONDS)
                    expired.assertFailure(TimeoutException::class.java)
                    disposed.assertEmpty()
                    assertNull(origin.takeRequest(200, MILLISECONDS))
                } finally {
                    expired.dispose()
                    disposed.dispose()
                    next.dispose()
                }
            } finally {
                releaseFirst.countDown()
                releaseOthers.countDown()
                held.forEach { it.awaitDone(5, SECONDS).dispose() }
            }
        }
    }

    listOf(
        "ci.example.com", "http://ci.example.com", "https:///ci.example.com",
        "https://ci.example.com:0", "https://ci.example.com:65536", "https://ci.example.com/team/",
        "https://ci.example.com/api/v2/", "https://ci.example.com/a/..",
        "https://user@ci.example.com", "https://ci.example.com/?", "https://ci.example.com/#",
        "https://ci.example.com/invalid path",
    ).forEach { url ->
        test("rejects $url in both Server factories") {
            assertThrows(IllegalArgumentException::class.java) { CircleCIAPIClient.server(token, url) }
            assertThrows(IllegalArgumentException::class.java) { CircleCIAPIClient.serverAsync(token, url) }
        }
    }

    listOf(false, true).forEach { asynchronous ->
        val mode = if (asynchronous) "asynchronous" else "synchronous"

        listOf(listOf("/api/v2/me"), listOf("/api/v2/me", "/redirected-me")).forEach { paths ->
            test("omits the token from V2 error request diagnostics for ${paths.joinToString(" -> ")} in $mode mode") {
                MockWebServer().use { origin ->
                    origin.useHttps(serverTls.sslSocketFactory())
                    origin.start()
                    paths.drop(1).forEach { origin.enqueue(redirect(it)) }
                    origin.enqueue(MockResponse(code = 403))
                    val client = CircleCIAPIClient.server(token, origin.url("/").toString(), asynchronous, transport)

                    val error = assertThrows(HttpException::class.java) { client.getMe().blockingSingle() }
                    assertEquals(403, error.code())
                    val response = requireNotNull(error.response()).raw()
                    assertEquals(paths.last(), response.request.url.encodedPath)
                    listOf(response.request, requireNotNull(response.networkResponse).request).forEach { request ->
                        assertNull(request.header("Circle-Token"))
                        assertFalse(request.toString().contains(token))
                    }
                    paths.forEach { path ->
                        val request = requireNotNull(origin.takeRequest(5, SECONDS))
                        assertEquals(path, request.target)
                        assertEquals(token, request.headers["Circle-Token"])
                    }
                }
            }
        }

        test("lists contexts by owner ID with type and pagination in $mode mode") {
            MockWebServer().use { origin ->
                origin.useHttps(serverTls.sslSocketFactory())
                origin.start()
                origin.enqueue(MockResponse(body = """{"items":[],"next_page_token":null}"""))
                val client = CircleCIAPIClient.server(token, origin.url("/").toString(), asynchronous, transport)

                client.listContexts("org-id", null, "organization", "page + token").blockingSingle()

                assertEquals(
                    "/api/v2/context?owner-id=org-id&owner-type=organization&page-token=page%20%2B%20token",
                    origin.takeRequest(5, SECONDS)?.target
                )
            }
        }

        test("sends authenticated V2 workflow and job requests in $mode mode") {
            MockWebServer().use { origin ->
                origin.useHttps(serverTls.sslSocketFactory())
                origin.start()
                origin.enqueue(MockResponse(body = """{"items":[],"next_page_token":"next"}"""))
                origin.enqueue(MockResponse(body = jobDetailsJson("gh/org/repo")))
                val url = origin.url("/").toString()
                val client = CircleCIAPIClient.server(
                    token, if (asynchronous) url else url.removeSuffix("/"), asynchronous, transport,
                )
                val caller = Thread.currentThread()
                val page = client.getWorkflowJobs("workflow-id")
                    .doOnNext { assertEquals(asynchronous, Thread.currentThread() !== caller) }
                    .blockingSingle()
                assertEquals("next", page.nextPageToken)
                val details = client.getJobDetails("gh/org/repo", "123").blockingSingle()
                assertEquals("build", details.name)
                assertEquals("gh/org/repo", details.project.slug)
                assertEquals("Job completed", details.messages.single().message)

                listOf("/api/v2/workflow/workflow-id/job", "/api/v2/project/gh%2Forg%2Frepo/job/123").forEach { path ->
                    val request = origin.takeRequest(5, SECONDS)!!
                    assertEquals(path, request.target)
                    assertEquals(token, request.headers["Circle-Token"])
                }
            }
        }

        test("waits for a workflow with authenticated V2 requests in $mode mode") {
            MockWebServer().use { origin ->
                origin.useHttps(serverTls.sslSocketFactory())
                origin.start()
                listOf("on_hold", "success").forEach { status ->
                    origin.enqueue(MockResponse(body = """{"id":"workflow-id","status":"$status"}"""))
                }
                val client = CircleCIAPIClient.server(token, origin.url("/").toString(), asynchronous, transport)

                val workflow = client.waitForWorkflow("workflow-id", 1.milliseconds, 5.seconds).blockingGet()
                assertEquals("success", workflow.status)
                assertEquals("workflow-id", workflow.id)
                repeat(2) {
                    val request = requireNotNull(origin.takeRequest(5, SECONDS))
                    assertEquals("/api/v2/workflow/workflow-id", request.target)
                    assertEquals(token, request.headers["Circle-Token"])
                }
            }
        }

        test("streams a same-origin artifact from the second page with the instance token in $mode mode") {
            MockWebServer().use { origin ->
                origin.useHttps(serverTls.sslSocketFactory())
                origin.start()
                val artifactUrl = origin.url("/artifact")
                val firstItem = """{"url":"${origin.url("/other")}","path":"other.txt","node_index":0}"""
                val report = """{"url":"$artifactUrl","path":"reports/junit.xml","node_index":0}"""
                origin.enqueue(MockResponse(body = """{"items":[$firstItem],"next_page_token":"next"}"""))
                origin.enqueue(MockResponse(body = """{"items":[$report],"next_page_token":"unused"}"""))
                origin.enqueue(MockResponse(body = "artifact-body"))
                val client = CircleCIAPIClient.server(token, origin.url("/").toString(), asynchronous, transport)

                val artifact = requireNotNull(client.jobArtifacts("gh/org/repo", "123")
                    .filter { it.path == "reports/junit.xml" }
                    .firstElement()
                    .blockingGet())
                val body = client.downloadArtifact(artifact) { it.reader().readText() }.blockingGet()
                assertEquals("artifact-body", body)

                val artifactsPath = "/api/v2/project/gh%2Forg%2Frepo/123/artifacts"
                listOf(artifactsPath, "$artifactsPath?page-token=next", "/artifact").forEach { target ->
                    val request = requireNotNull(origin.takeRequest(5, SECONDS))
                    assertEquals(target, request.target)
                    assertEquals(token, request.headers["Circle-Token"])
                }
                assertEquals(3, origin.requestCount)
            }
        }

        test("sends the instance token only to the configured artifact origin in $mode mode") {
            val instanceUrl = "https://ci.example.com:8443"
            val headersByUrl = mutableMapOf<String, String?>()
            val recordingTransport = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                headersByUrl[request.url.toString()] = request.header("Circle-Token")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("artifact-body".toResponseBody()).build()
            }.build()
            val client = CircleCIAPIClient.server(token, instanceUrl, asynchronous, recordingTransport)
            val expectedHeaders = mapOf(
                "$instanceUrl/artifact" to token,
                "https://ci.example.com/artifact" to null,
                "https://circleci.com/artifact" to null,
                "https://dl.circleci.com/artifact" to null,
                "https://output.circle-artifacts.com/artifact" to null,
            )
            expectedHeaders.keys.forEach { url ->
                val body = client.downloadArtifact(Artifact(url, "report", 0)) { it.reader().readText() }.blockingGet()
                assertEquals("artifact-body", body)
            }
            assertEquals(expectedHeaders, headersByUrl)
        }

        test("follows an allowed cross-origin artifact redirect without the instance token in $mode mode") {
            MockWebServer().use { origin ->
                MockWebServer().use { target ->
                    origin.useHttps(serverTls.sslSocketFactory())
                    target.useHttps(serverTls.sslSocketFactory())
                    origin.start()
                    target.start()
                    origin.enqueue(redirect(target.url("/blob").toString()))
                    target.enqueue(MockResponse(body = "blob"))
                    val client = CircleCIAPIClient.server(token, origin.url("/").toString(), asynchronous, transport,
                        privateArtifactOrigins = setOf(target.url("/").toString()))
                    val artifact = Artifact(origin.url("/artifact").toString(), "report", 0)

                    val body = client.downloadArtifact(artifact) { it.reader().readText() }.blockingGet()
                    assertEquals("blob", body)

                    assertEquals(token, origin.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
                    val redirectedRequest = requireNotNull(target.takeRequest(5, SECONDS))
                    assertEquals("/blob", redirectedRequest.target)
                    assertNull(redirectedRequest.headers["Circle-Token"])
                }
            }
        }

        test("V2 API calls stop at a cross-origin HTTPS redirect in $mode mode") {
            MockWebServer().use { origin ->
                MockWebServer().use { target ->
                    origin.useHttps(serverTls.sslSocketFactory())
                    target.useHttps(serverTls.sslSocketFactory())
                    origin.start()
                    target.start()
                    target.enqueue(MockResponse(body = """{"items":[]}"""))
                    origin.enqueue(MockResponse(code = 302, headers = headersOf("Location", target.url("/").toString())))
                    val client = CircleCIAPIClient.server(token, origin.url("/").toString(), asynchronous, transport)

                    client.getWorkflowJobs("workflow-id").test().awaitDone(5, SECONDS)
                        .assertError { it is HttpException && it.code() == 302 }
                    assertEquals(token, origin.takeRequest(5, SECONDS)!!.headers["Circle-Token"])
                    assertEquals(0, target.requestCount)
                }
            }
        }
    }
})

private fun redirect(location: String, status: Int = 302) =
    MockResponse(code = status, headers = headersOf("Location", location))
