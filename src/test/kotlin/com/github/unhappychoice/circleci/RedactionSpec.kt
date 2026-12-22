package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.Build
import com.github.unhappychoice.circleci.v2.request.MakeDecisionRequest
import java.lang.ref.WeakReference
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek

object RedactionSpec : Spek({
    test("redacts decoded shell commands in legacy build, step, and action strings") {
        val credential = "synthetic-upload-token"
        val command = "upload-coverage --token $credential"
        val json = """{"steps":[{"name":"$command","actions":[{"name":"$command","bash_command":"$command"}]}]}"""
        val retrofit = CircleCIAPIClient("test-token").retrofitV1("https://circleci.com/api/v1/")
        val converter = retrofit.responseBodyConverter<Build>(Build::class.java, emptyArray())
        val build = checkNotNull(json.toResponseBody().use { converter.convert(it) })
        val step = checkNotNull(build.steps).single()
        val action = step.actions.single()

        assertEquals(command, step.name)
        assertEquals(command, action.name)
        assertEquals(command, action.bashCommand)
        listOf(action.toString(), step.toString(), build.toString()).forEach { description ->
            assertFalse(description.contains(credential))
            assertTrue(description.contains("name=[REDACTED]"))
            assertTrue(description.contains("bashCommand=[REDACTED]"))
        }
    }

    test("redacts the configuration and metadata in a policy decision request") {
        val request = MakeDecisionRequest("configuration-sentinel", mapOf("caller" to "metadata-sentinel"))

        assertEquals("MakeDecisionRequest(input=[REDACTED], metadata=[REDACTED])", request.toString())
    }

    test("renders annotated properties as [REDACTED] and keeps others visible, in declaration order") {
        val model = RedactionSpecModel(name = "example", secret = "dummy-secret", count = 2)

        assertEquals("RedactionSpecModel(name=example, secret=[REDACTED], count=2)", model.toString())
    }

    test("redacts a null sensitive property without printing its value") {
        val model = RedactionSpecModel(name = "example", secret = null, count = 0)

        assertEquals("RedactionSpecModel(name=example, secret=[REDACTED], count=0)", model.toString())
    }

    test("skips initialization-only parameters while rendering constructor properties in order") {
        val model = InitializationOnlyModel(" raw ", "dummy-secret", 2)

        assertEquals("InitializationOnlyModel(secret=[REDACTED], count=2)", redactedToString(model))
    }

    test("falls back to declared properties when the class has no primary constructor") {
        val model = NoPrimaryConstructorModel("example", "dummy-secret")

        val description = model.toString()
        assertTrue(description.startsWith("NoPrimaryConstructorModel("))
        assertTrue(description.contains("name=example"))
        assertTrue(description.contains("secret=[REDACTED]"))
        assertFalse(description.contains("dummy-secret"))
    }

    test("reuses cached per-class metadata instead of re-deriving it on every call") {
        val type = RedactionSpecModel::class.java
        redactionMetadataCache.remove(type)

        redactedToString(RedactionSpecModel(name = "example", secret = "dummy-secret", count = 1))
        val fieldsAfterFirstCall = redactionMetadataCache.get(type)

        redactedToString(RedactionSpecModel(name = "other", secret = "other-secret", count = 2))
        assertSame(fieldsAfterFirstCall, redactionMetadataCache.get(type))
    }

    test("allows disposable class loaders to be collected after rendering their instances") {
        val loaders = List(2) { renderWithDisposableLoader() }

        repeat(50) {
            if (loaders.all { it.refersTo(null) }) return@test
            System.gc()
            Thread.sleep(20)
        }

        loaders.forEach { assertNull(it.get(), "Redaction metadata retained a disposable class loader") }
    }
})

private fun renderWithDisposableLoader(): WeakReference<ClassLoader> {
    val fixture = RedactionSpecModel::class.java
    val bytes = checkNotNull(fixture.getResourceAsStream("${fixture.simpleName}.class")).use { it.readBytes() }
    val loader = object : ClassLoader(fixture.classLoader) {
        fun defineFixture(): Class<*> = defineClass(fixture.name, bytes, 0, bytes.size)
    }
    val constructor = loader.defineFixture().declaredConstructors.single()
    constructor.isAccessible = true
    val model = constructor.newInstance("example", "dummy-secret", 2)
    assertEquals("RedactionSpecModel(name=example, secret=[REDACTED], count=2)", redactedToString(model))
    return WeakReference(loader)
}

private data class RedactionSpecModel(
    val name: String,
    @Redacted val secret: String?,
    val count: Int
) {
    override fun toString() = redactedToString(this)
}

private class InitializationOnlyModel(
    raw: String,
    @Redacted val secret: String,
    val count: Int
) {
    val name = raw.trim()
}

private class NoPrimaryConstructorModel {
    val name: String
    @Redacted val secret: String?

    constructor(name: String, secret: String?) {
        this.name = name
        this.secret = secret
    }

    override fun toString() = redactedToString(this)
}
