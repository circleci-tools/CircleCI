package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.RunError
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.spekframework.spek2.Spek

object RunResponseCompatibilitySpec : Spek({
    val errors = listOf(RunError("config", "Invalid workflow"))
    val string = String::class.java

    test("retains the original run attributes JVM constructor and copy methods") {
        val original = RunResponse.Attributes("created", null)
        val withErrors = original.copy(errors = errors, createdAt = "2026-01-01T00:00:00Z", number = 2147483648L)

        assertLegacyMethods(
            original, withErrors, withErrors.copy(phase = "errored"),
            arrayOf(string, string), arrayOf("created", null), arrayOf("errored", null), 0b10
        )
    }

    test("retains the original run list attributes JVM constructor and copy methods") {
        val original = RunListResponse.Attributes("created", null, "2026-01-01T00:00:00Z", 42L)
        val withErrors = original.copy(errors = errors)

        assertLegacyMethods(
            original, withErrors, withErrors.copy(number = 43L),
            arrayOf(string, string, string, Long::class.javaPrimitiveType!!),
            arrayOf<Any?>("created", null, original.createdAt, 42L), arrayOf(null, null, null, 43L), 0b0111
        )
    }

    test("retains the run attributes JVM constructor and copy methods with errors") {
        val original = RunResponse.Attributes("created", null, errors)
        val withMetadata = original.copy(createdAt = "2026-01-01T00:00:00Z", number = 2147483648L)
        val parameterTypes = arrayOf(string, string, List::class.java)

        assertLegacyMethods(
            original, withMetadata, withMetadata.copy(phase = "errored"),
            parameterTypes, arrayOf("created", null, errors), arrayOf("errored", null, null), 0b110
        )

        val defaultConstructor = original.javaClass.getConstructor(
            *parameterTypes, Int::class.javaPrimitiveType, Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        )
        assertEquals(original.copy(errors = null), defaultConstructor.newInstance("created", null, errors, 0b100, null))
        val copy = original.javaClass.getMethod("copy", *parameterTypes)
        assertEquals(withMetadata.copy(errors = null), copy.invoke(withMetadata, "created", null, null))
    }
})

private fun assertLegacyMethods(
    original: Any,
    withErrors: Any,
    updated: Any,
    parameterTypes: Array<out Class<*>>,
    arguments: Array<out Any?>,
    copyArguments: Array<out Any?>,
    mask: Int
) {
    val type = original.javaClass
    val copy = type.getMethod("copy", *parameterTypes)
    val copyWithDefaults = type.getMethod(
        "copy\$default", type, *parameterTypes, Int::class.javaPrimitiveType, Any::class.java
    )
    assertEquals(original, type.getConstructor(*parameterTypes).newInstance(*arguments))
    assertEquals(withErrors, copy.invoke(withErrors, *arguments))
    assertEquals(updated, copyWithDefaults.invoke(null, withErrors, *copyArguments, mask, null))
    val allDefaultsMask = (1 shl parameterTypes.size) - 1
    assertEquals(withErrors, copyWithDefaults.invoke(null, withErrors, *copyArguments, allDefaultsMask, null))
}
