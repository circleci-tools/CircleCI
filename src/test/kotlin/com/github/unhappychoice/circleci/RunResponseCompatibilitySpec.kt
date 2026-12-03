package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunError
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.RunWarning
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object RunResponseCompatibilitySpec : Spek({
    val errors = listOf(RunError("config", "Invalid workflow"))
    val string = String::class.java

    test("retains the original run attributes JVM constructor and copy methods") {
        val original = RunResponse.Attributes("created", null)
        val withDiagnostics = original.copy(errors = errors, warnings = listOf(RunWarning("config", "Check the configuration")))

        assertLegacyMethods(
            original, withDiagnostics, withDiagnostics.copy(phase = "errored"),
            arrayOf(string, string), arrayOf("created", null), arrayOf("errored", null), 0b10
        )
    }

    test("retains the original run list attributes JVM constructor and copy methods") {
        val original = RunListResponse.Attributes("created", null, "2026-01-01T00:00:00Z", 42L)
        val withDiagnostics = original.copy(errors = errors, warnings = listOf(RunWarning("config", "Check the configuration")))

        assertLegacyMethods(
            original, withDiagnostics, withDiagnostics.copy(number = 43L),
            arrayOf(string, string, string, Long::class.javaPrimitiveType!!),
            arrayOf<Any?>("created", null, original.createdAt, 42L), arrayOf(null, null, null, 43L), 0b0111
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
    val defaultConstructor = type.constructors.single { candidate ->
        candidate.parameterTypes.dropLast(2) == legacyParameterTypes && candidate.parameterCount == legacyParameterTypes.size + 2
    }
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
    val allDefaultsMask = (1 shl parameterTypes.size) - 1
    val legacyAllDefaultsMask = (1 shl legacyParameterTypes.size) - 1
    assertEquals(
        withDiagnostics,
        legacyCopyWithDefaults.invoke(null, withDiagnostics, *copyArguments, null, legacyAllDefaultsMask, null)
    )

    val copy = type.getMethod("copy", *parameterTypes)
    val copyWithDefaults = type.getMethod(
        "copy\$default", type, *parameterTypes, Int::class.javaPrimitiveType, Any::class.java
    )
    assertEquals(original, type.getConstructor(*parameterTypes).newInstance(*arguments))
    assertEquals(withDiagnostics, copy.invoke(withDiagnostics, *arguments))
    assertEquals(updated, copyWithDefaults.invoke(null, withDiagnostics, *copyArguments, mask, null))
    assertEquals(withDiagnostics, copyWithDefaults.invoke(null, withDiagnostics, *copyArguments, allDefaultsMask, null))
}
