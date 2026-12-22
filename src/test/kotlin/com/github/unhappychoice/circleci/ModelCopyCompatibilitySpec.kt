package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreateUsageExportRequest
import com.github.unhappychoice.circleci.v2.response.ProjectEnvironmentVariable
import com.github.unhappychoice.circleci.v2.response.RollbackProjectResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object ModelCopyCompatibilitySpec : Spek({
    test("legacy usage export copies preserve shared organization IDs") {
        val request = CreateUsageExportRequest("2026-01-01T00:00:00Z", "2026-01-31T00:00:00Z", listOf("org-id"))
        val start = "2026-01-02T00:00:00Z"
        val end = "2026-01-30T00:00:00Z"

        assertEquals(request.copy(startDate = start, endDate = end), legacyCopy(request, start, end))
        assertEquals(request.copy(endDate = end), legacyCopyDefault(request, 1, null, end))
        assertEquals(request.copy(startDate = start), legacyCopyDefault(request, 2, start, null))
    }

    test("legacy project environment variable copies preserve the creation timestamp") {
        val variable = ProjectEnvironmentVariable("OLD_NAME", "old-value", "2026-01-01T00:00:00Z")

        assertEquals(variable.copy(name = "NEW_NAME", value = "new-value"), legacyCopy(variable, "NEW_NAME", "new-value"))
        assertEquals(variable.copy(value = "new-value"), legacyCopyDefault(variable, 1, null, "new-value"))
        assertEquals(variable.copy(name = "NEW_NAME"), legacyCopyDefault(variable, 2, "NEW_NAME", null))
    }

    test("legacy rollback copies preserve the ID and rollback type") {
        val response = RollbackProjectResponse("Old message", "rollback-id", "config")

        assertEquals(response.copy(message = "New message"), legacyCopy(response, "New message"))
        assertEquals(response, legacyCopyDefault(response, 1, null))

        val responseWithoutMessage = response.copy(message = null)
        assertEquals(responseWithoutMessage, legacyCopyDefault(responseWithoutMessage, 1, null))
    }

    test("legacy trigger run data copies preserve references") {
        val references = TriggerRunResponse.References(TriggerRunResponse.Project("project-id"))
        val data = TriggerRunResponse.Data("old-run-id", references)

        assertEquals(data.copy(id = "new-run-id"), legacyCopy(data, "new-run-id"))
        assertEquals(data, legacyCopyDefault(data, 1, null))
    }
})

private fun legacyCopy(receiver: Any, vararg args: String): Any {
    val parameterTypes = args.map { String::class.java }.toTypedArray()
    return receiver.javaClass.getMethod("copy", *parameterTypes).invoke(receiver, *args)
}

private fun legacyCopyDefault(receiver: Any, mask: Int, vararg args: String?): Any {
    val type = receiver.javaClass
    val parameterTypes = args.map { String::class.java }.toTypedArray()
    val copyDefault = type.getMethod("copy\$default", type, *parameterTypes, Int::class.javaPrimitiveType, Any::class.java)
    return copyDefault.invoke(null, receiver, *args, mask, null)
}
