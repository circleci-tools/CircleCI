package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.RerunWorkflowRequest
import com.github.unhappychoice.circleci.v2.response.WorkflowId
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpServer
import io.reactivex.rxjava3.core.Observable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import java.net.InetSocketAddress

object WorkflowRerunSpec : Spek({
    test("reruns a workflow with an empty JSON object when options are omitted") {
        assertRerun("{}") { it.rerunWorkflow("workflow-id") }
    }

    test("preserves a nonblank workflow ID unchanged") {
        withRerunResponse("{}", """{"workflow_id":" rerun-id "}""") {
            it.rerunWorkflow("workflow-id").test().assertResult(WorkflowId(" rerun-id "))
        }
    }

    listOf(
        "null",
        "[]",
        "{}",
        """{"workflow_id":null}""",
        """{"workflow_id":""}""",
        """{"workflow_id":"  "}""",
        """{"workflow_id":123}""",
        """{"workflow_id":false}"""
    ).forEach { response ->
        test("rejects a rerun response with an unusable workflow ID: $response") {
            withRerunResponse("{}", response) {
                it.rerunWorkflow("workflow-id").test().assertFailure(JsonSyntaxException::class.java)
            }
        }
    }

    test("reruns a workflow with omitted options through the JVM compatibility bridge") {
        val clientType = CircleCIAPIClientV2::class.java
        val bridge = clientType.declaredClasses.single { it.simpleName == "DefaultImpls" }
        val rerunWithDefaults = bridge.getMethod(
            "rerunWorkflow\$default",
            clientType, String::class.java, RerunWorkflowRequest::class.java, Int::class.javaPrimitiveType, Any::class.java
        )
        val omittedRequestMask = 0b10

        assertRerun("{}") { client ->
            @Suppress("UNCHECKED_CAST")
            (rerunWithDefaults.invoke(null, client, "workflow-id", null, omittedRequestMask, null) as Observable<WorkflowId>)
        }
    }

    test("reruns a workflow from the failed job") {
        assertRerun("""{"from_failed":true}""") {
            it.rerunWorkflow("workflow-id", RerunWorkflowRequest(fromFailed = true))
        }
    }

    test("allows disabled job-specific options without jobs") {
        assertRerun("""{"enable_ssh":false,"sparse_tree":false}""") {
            it.rerunWorkflow("workflow-id", RerunWorkflowRequest(enableSsh = false, sparseTree = false))
        }
    }

    test("preserves an explicit empty jobs array without rerun options") {
        assertRerun("""{"jobs":[]}""") {
            it.rerunWorkflow("workflow-id", RerunWorkflowRequest(jobs = emptyList()))
        }
    }

    test("rejects selected jobs combined with a rerun from the failed job") {
        assertThrows(IllegalArgumentException::class.java) {
            RerunWorkflowRequest(jobs = listOf("job-id"), fromFailed = true)
        }
    }

    test("rejects an explicit empty jobs array when rerunning from the failed job") {
        assertThrows(IllegalArgumentException::class.java) {
            RerunWorkflowRequest(jobs = emptyList(), fromFailed = true)
        }
    }

    listOf(null, emptyList<String>()).forEach { jobs ->
        test("rejects SSH reruns with jobs = $jobs") {
            assertThrows(IllegalArgumentException::class.java) { RerunWorkflowRequest(jobs = jobs, enableSsh = true) }
        }

        test("rejects sparse tree reruns with jobs = $jobs") {
            assertThrows(IllegalArgumentException::class.java) { RerunWorkflowRequest(jobs = jobs, sparseTree = true) }
        }
    }

    test("rejects SSH reruns with a whitespace-only job ID") {
        assertThrows(IllegalArgumentException::class.java) {
            RerunWorkflowRequest(jobs = listOf("   "), enableSsh = true)
        }
    }

    test("rejects sparse tree reruns with an empty job ID") {
        assertThrows(IllegalArgumentException::class.java) {
            RerunWorkflowRequest(jobs = listOf(""), sparseTree = true)
        }
    }

    test("rejects a blank job ID among selected jobs without rerun options") {
        assertThrows(IllegalArgumentException::class.java) {
            RerunWorkflowRequest(jobs = listOf("job-id", "\t"))
        }
    }

    test("serializes explicit workflow rerun options") {
        assertRerun("""{"jobs":["job-id"],"from_failed":false,"sparse_tree":true}""") {
            it.rerunWorkflow(
                "workflow-id",
                RerunWorkflowRequest(jobs = listOf("job-id"), fromFailed = false, sparseTree = true)
            )
        }
    }

    test("reruns selected jobs with SSH enabled") {
        assertRerun("""{"jobs":["job-id"],"enable_ssh":true}""") {
            it.rerunWorkflow("workflow-id", RerunWorkflowRequest(jobs = listOf("job-id"), enableSsh = true))
        }
    }

    test("retains the original JVM constructors for compiled callers") {
        val requestType = RerunWorkflowRequest::class.java
        val constructor = requestType.getConstructor(*legacyOptionTypes)
        val defaultConstructor = requestType.getConstructor(
            *legacyOptionTypes, Int::class.javaPrimitiveType, Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        )

        assertEquals(RerunWorkflowRequest(), requestType.getConstructor().newInstance())
        assertEquals(
            RerunWorkflowRequest(listOf("job-id"), false, true),
            constructor.newInstance(listOf("job-id"), false, true)
        )
        assertEquals(
            RerunWorkflowRequest(fromFailed = false),
            defaultConstructor.newInstance(null, false, null, 0b101, null)
        )
    }

    test("preserves sparse tree and SSH options when a legacy caller copies a rerun for other jobs") {
        val request = RerunWorkflowRequest(jobs = listOf("original"), sparseTree = true, enableSsh = true)
        val keepFromFailedAndSparseTree = 0b110
        val copy = legacyCopyWithDefaults.invoke(
            null, request, listOf("replacement"), null, null, keepFromFailedAndSparseTree, null
        ) as RerunWorkflowRequest

        assertRerun("""{"jobs":["replacement"],"sparse_tree":true,"enable_ssh":true}""") {
            it.rerunWorkflow("workflow-id", copy)
        }
    }

    test("retains the original JVM copy methods for compiled callers") {
        val requestType = RerunWorkflowRequest::class.java
        val copy = requestType.getMethod("copy", *legacyOptionTypes)
        val request = RerunWorkflowRequest(listOf("job-id"), fromFailed = false, sparseTree = true, enableSsh = true)

        assertEquals(request.copy(fromFailed = null, sparseTree = false), copy.invoke(request, request.jobs, null, false))
        assertEquals(
            request.copy(sparseTree = false),
            legacyCopyWithDefaults.invoke(null, request, null, true, false, 0b011, null)
        )
    }
})

private val legacyOptionTypes = arrayOf(List::class.java, Boolean::class.javaObjectType, Boolean::class.javaObjectType)

private val legacyCopyWithDefaults = RerunWorkflowRequest::class.java.getMethod(
    "copy\$default", RerunWorkflowRequest::class.java, *legacyOptionTypes, Int::class.javaPrimitiveType, Any::class.java
)

private fun assertRerun(expectedBody: String, rerun: (CircleCIAPIClientV2) -> Observable<WorkflowId>) {
    withRerunResponse(expectedBody, """{"workflow_id":"rerun-id"}""") { client ->
        rerun(client).test().assertResult(WorkflowId("rerun-id"))
    }
}

private fun withRerunResponse(expectedBody: String, responseBody: String, verify: (CircleCIAPIClientV2) -> Unit) {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/api/v2/workflow/workflow-id/rerun") { exchange ->
        exchange.use {
            val body = it.requestBody.bufferedReader().use { reader -> reader.readText() }
            val matches = it.requestMethod == "POST" &&
                it.requestURI.path == "/api/v2/workflow/workflow-id/rerun" &&
                JsonParser.parseString(body) == JsonParser.parseString(expectedBody)
            val response = responseBody.toByteArray()
            it.responseHeaders.set("Content-Type", "application/json")
            it.sendResponseHeaders(if (matches) 202 else 400, response.size.toLong())
            it.responseBody.write(response)
        }
    }
    server.start()
    try {
        val client = CircleCIAPIClient("test-token").clientV2("http://127.0.0.1:${server.address.port}/api/v2/")
        verify(client)
    } finally {
        server.stop(0)
    }
}
