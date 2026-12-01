package com.github.unhappychoice.circleci

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.http.POST

object LegacyEndpointSunsetSpec : Spek({
  val routes = mapOf(
    "retryBuild" to "/{build_num}/retry",
    "triggerNewBuild" to "",
    "triggerNewBuildWithBranch" to "/tree/{branch}"
  )

  mapOf(
    CircleCIAPIClientV1::class.java to "project/{username}/{project}",
    CircleCIAPIClientV1_1::class.java to "project/{vcs-type}/{username}/{project}"
  ).forEach { (client, prefix) ->
    test("${client.simpleName} marks the retiring POST routes with migration guidance") {
      val expected = if (client == CircleCIAPIClientV1_1::class.java) {
        routes + ("triggerPipeline" to "/build")
      } else {
        routes
      }
      val deprecatedRoutes = client.declaredMethods.mapNotNull { method ->
        val route = method.getAnnotation(POST::class.java)?.value ?: return@mapNotNull null
        val warning = method.getAnnotation(Deprecated::class.java) ?: return@mapNotNull null
        assertEquals(DeprecationLevel.WARNING, warning.level)
        assertTrue(warning.message.contains("February 1, 2027"), method.name)
        assertTrue(warning.message.contains("HTTP 410"), method.name)
        if (method.name == "retryBuild") {
          assertTrue(warning.message.contains("POST /api/v3/workflows/{workflow-id}/rerun"), method.name)
          assertTrue(warning.message.contains("CircleCIAPIClient.server(...).rerunWorkflow"), method.name)
        } else {
          assertTrue(warning.message.contains("clientV3().triggerRun"), method.name)
          assertTrue(warning.message.contains("CircleCIAPIClient.server(...).triggerPipelineRun"), method.name)
        }
        method.name to route
      }.toMap()
      assertEquals(expected.mapValues { (_, suffix) -> prefix + suffix }, deprecatedRoutes)
    }
  }
})
