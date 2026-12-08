package com.github.unhappychoice.circleci

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.http.POST

object LegacyEndpointSunsetSpec : Spek({
    val clients = listOf(CircleCIAPIClientV1::class.java, CircleCIAPIClientV1_1::class.java)

    clients.forEach { client ->
        test("${client.simpleName} warns on each retiring endpoint it exposes") {
            val project = if (client == CircleCIAPIClientV1::class.java) {
                "project/{username}/{project}"
            } else {
                "project/{vcs-type}/{username}/{project}"
            }
            val retry = "$project/{build_num}/retry"
            val triggers = setOf(project, "$project/tree/{branch}") +
                if (client == CircleCIAPIClientV1_1::class.java) setOf("$project/build") else emptySet()

            val warnings = client.declaredMethods.mapNotNull { method ->
                val route = method.getAnnotation(POST::class.java) ?: return@mapNotNull null
                val warning = method.getAnnotation(Deprecated::class.java) ?: return@mapNotNull null
                route.value to warning.message
            }.toMap()

            assertEquals(triggers + retry, warnings.keys)
            warnings.forEach { (route, message) ->
                assertTrue("February 1, 2027" in message && "HTTP 410 Gone" in message, route)
                val cloud = if (route == retry) "/api/v3/workflows/{workflow-id}/rerun" else "triggerRun()"
                val server = if (route == retry) "rerunWorkflow" else "triggerNewPipeline(projectSlug, request)"
                assertTrue("CircleCI Cloud" in message && cloud in message, route)
                assertTrue("CircleCI Server" in message && server in message, route)
                if (route in triggers) {
                    val cloudGuidance = message.substringBefore("For CircleCI Server")
                    val serverGuidance = message.substringAfter("For CircleCI Server")
                    assertTrue("pipeline definition ID" in cloudGuidance, route)
                    assertTrue("TriggerNewPipelineRequest" in serverGuidance, route)
                    assertTrue("top-level branch or tag and parameters" in serverGuidance, route)
                }
            }
        }
    }
})
