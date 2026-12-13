package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunError
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.RunWarning
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object RunResponseCompatibilitySpec : Spek({
    val errors = listOf(RunError("config", "Invalid workflow"))
    val warnings = listOf(RunWarning("config", "Check the configuration"))
    val string = String::class.java

    test("retains the original run attributes JVM constructor and copy methods") {
        val original = RunResponse.Attributes("created", null)
        val withDiagnostics = original.copy(
            errors = errors,
            warnings = warnings,
            createdAt = "2026-01-01T00:00:00Z",
            number = 2147483648L
        )

        assertLegacyMethods(
            original, withDiagnostics, withDiagnostics.copy(phase = "errored"),
            arrayOf(string, string), arrayOf("created", null), arrayOf("errored", null), 0b10
        )
    }

    test("retains the original run list attributes JVM constructor and copy methods") {
        val original = RunListResponse.Attributes("created", null, "2026-01-01T00:00:00Z", 42L)
        val workflows = RunListResponse.WorkflowSummary(
            listOf(RunListResponse.Workflow("workflow-id")), mapOf("ended" to 1), mapOf("succeeded" to 1), 1, false
        )
        val withDiagnostics = original.copy(errors = errors, warnings = warnings, workflows = workflows)
        val parameterTypes = arrayOf(string, string, string, Long::class.javaPrimitiveType!!)

        assertLegacyMethods(
            original, withDiagnostics, withDiagnostics.copy(number = 43L),
            parameterTypes,
            arrayOf<Any?>("created", null, original.createdAt, 42L), arrayOf(null, null, null, 43L), 0b0111
        )
        val type = original.javaClass
        val copy = type.getMethod("copy", *parameterTypes)
        val copyWithErrors = type.getMethod("copy", *parameterTypes, List::class.java)
        assertEquals(
            withDiagnostics.copy(number = 43L),
            copy.invoke(withDiagnostics, original.phase, original.currentOutcome, original.createdAt, 43L)
        )
        assertEquals(
            withDiagnostics.copy(number = 43L, errors = null),
            copyWithErrors.invoke(withDiagnostics, original.phase, original.currentOutcome, original.createdAt, 43L, null)
        )
    }

    test("retains the run list attributes JVM constructor and copy methods with warnings") {
        val createdAt = "2026-01-01T00:00:00Z"
        val original = RunListResponse.Attributes("created", null, createdAt, 42L, errors, warnings)
        val workflows = RunListResponse.WorkflowSummary(emptyList(), emptyMap(), emptyMap(), 0, false)
        val withWorkflows = original.copy(workflows = workflows)
        val parameterTypes = arrayOf(string, string, string, Long::class.javaPrimitiveType!!, List::class.java, List::class.java)

        assertLegacyCopy(
            original, withWorkflows, withWorkflows.copy(number = 43L),
            parameterTypes, arrayOf("created", null, createdAt, 42L, errors, warnings),
            arrayOf(null, null, null, 43L, null, null), 0b110111
        )
        val defaultConstructor = original.javaClass.getConstructor(
            *parameterTypes, Int::class.javaPrimitiveType, Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        )
        assertEquals(
            original.copy(errors = null, warnings = null),
            defaultConstructor.newInstance("created", null, createdAt, 42L, errors, warnings, 0b110000, null)
        )
    }

    test("retains the run attributes JVM constructor and copy methods with warnings") {
        val original = RunResponse.Attributes("created", null, errors, warnings)
        val withMetadata = original.copy(createdAt = "2026-01-01T00:00:00Z", number = 2147483648L)
        val parameterTypes = arrayOf(string, string, List::class.java, List::class.java)

        assertLegacyCopy(
            original, withMetadata, withMetadata.copy(phase = "errored"),
            parameterTypes, arrayOf("created", null, errors, warnings), arrayOf("errored", null, null, null), 0b1110
        )

        val defaultConstructor = original.javaClass.getConstructor(
            *parameterTypes, Int::class.javaPrimitiveType, Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        )
        assertEquals(
            original.copy(errors = null, warnings = null),
            defaultConstructor.newInstance("created", null, errors, warnings, 0b1100, null)
        )
        val copy = original.javaClass.getMethod("copy", *parameterTypes)
        assertEquals(withMetadata.copy(warnings = null), copy.invoke(withMetadata, "created", null, errors, null))
    }

    test("retains the original JVM constructor and copy methods for list VCS refs") {
        val original = RunListResponse.Vcs("main", "abc123")
        val tagged = original.copy(tag = "v2.0.0")
        assertLegacyCopy(
            original, tagged, tagged.copy(revision = "def456"),
            arrayOf(string, string), arrayOf("main", "abc123"), arrayOf(null, "def456"), 0b01
        )
    }

    test("retains the original JVM constructor and copy methods for run details") {
        val attributes = RunResponse.Attributes("ended", "succeeded")
        val original = RunResponse.Data("run-id", attributes)
        val detail = original.copy(references = RunResponse.References(RunResponse.Event(null)))
        assertLegacyCopy(
            original, detail, detail.copy(id = "next-id"),
            arrayOf(string, RunResponse.Attributes::class.java), arrayOf("run-id", attributes),
            arrayOf("next-id", null), 0b10
        )
    }
})

private fun assertLegacyMethods(
    original: Any,
    withDiagnostics: Any,
    updated: Any,
    parameterTypes: Array<out Class<*>>,
    arguments: Array<out Any?>,
    copyArguments: Array<out Any?>,
    mask: Int
) {
    val type = original.javaClass
    val errors = type.getMethod("getErrors").invoke(withDiagnostics)
    val legacyParameterTypes = parameterTypes.toList() + List::class.java
    val constructor = type.getConstructor(*legacyParameterTypes.toTypedArray())
    val defaultConstructor = type.getConstructor(
        *legacyParameterTypes.toTypedArray(),
        Int::class.javaPrimitiveType,
        Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
    )
    assertEquals(errors, type.getMethod("getErrors").invoke(constructor.newInstance(*arguments, errors)))
    assertEquals(original, defaultConstructor.newInstance(*arguments, null, 1 shl parameterTypes.size, null))
    val legacyCopy = type.getMethod("copy", *legacyParameterTypes.toTypedArray())
    val legacyCopyWithDefaults = type.getMethod(
        "copy\$default", type, *legacyParameterTypes.toTypedArray(), Int::class.javaPrimitiveType, Any::class.java
    )
    assertEquals(withDiagnostics, legacyCopy.invoke(withDiagnostics, *arguments, errors))
    assertEquals(
        updated,
        legacyCopyWithDefaults.invoke(null, withDiagnostics, *copyArguments, null, mask or (1 shl parameterTypes.size), null)
    )
    val legacyAllDefaultsMask = (1 shl legacyParameterTypes.size) - 1
    assertEquals(
        withDiagnostics,
        legacyCopyWithDefaults.invoke(null, withDiagnostics, *copyArguments, null, legacyAllDefaultsMask, null)
    )

    assertLegacyCopy(original, withDiagnostics, updated, parameterTypes, arguments, copyArguments, mask)
}

private fun assertLegacyCopy(
    original: Any,
    withNewFields: Any,
    updated: Any,
    parameterTypes: Array<out Class<*>>,
    arguments: Array<out Any?>,
    copyArguments: Array<out Any?>,
    mask: Int
) {
    val type = original.javaClass
    val allDefaultsMask = (1 shl parameterTypes.size) - 1
    val copy = type.getMethod("copy", *parameterTypes)
    val copyWithDefaults = type.getMethod(
        "copy\$default", type, *parameterTypes, Int::class.javaPrimitiveType, Any::class.java
    )
    assertEquals(original, type.getConstructor(*parameterTypes).newInstance(*arguments))
    assertEquals(withNewFields, copy.invoke(withNewFields, *arguments))
    assertEquals(updated, copyWithDefaults.invoke(null, withNewFields, *copyArguments, mask, null))
    assertEquals(withNewFields, copyWithDefaults.invoke(null, withNewFields, *copyArguments, allDefaultsMask, null))
}
