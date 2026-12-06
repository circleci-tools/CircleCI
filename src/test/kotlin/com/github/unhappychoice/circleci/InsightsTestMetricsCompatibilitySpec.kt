package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.TestMetricsResponse.FailedTest
import com.github.unhappychoice.circleci.v2.response.TestMetricsResponse.SlowTest
import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object InsightsTestMetricsCompatibilitySpec : Spek({
    val defaultConstructorMarker = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
    val string = String::class.java
    val long = Long::class.javaPrimitiveType!!
    val int = Int::class.javaPrimitiveType!!

    test("uses the full decoded slow test duration for equality and hashing") {
        val gson = Gson()
        val (first, second, duplicate) = listOf("0.123456789", "0.123456790", "0.123456789").map { duration ->
            gson.fromJson("""{"test_name":"generatesReport","p95_duration":$duration}""", SlowTest::class.java)
        }

        assertEquals(first.p95Duration, second.p95Duration)
        assertNotEquals(first, second)
        assertNotEquals(first.hashCode(), second.hashCode())
        assertEquals(listOf(first, second), listOf(first, second, duplicate).distinct())
        assertEquals(first, duplicate)
        assertEquals(first.hashCode(), duplicate.hashCode())
    }

    test("retains the legacy failed test constructor with a default job name") {
        val constructor = FailedTest::class.java.getConstructor(string, string, string, long, long, string, int, defaultConstructorMarker)
        val result = constructor.newInstance("addsNumbers", "CalculatorTest", "CalculatorTest.kt", 1L, 2L, "ignored", 0b100000, null)

        assertEquals(FailedTest("addsNumbers", "CalculatorTest", "CalculatorTest.kt", 1L, 2L, p95Duration = null), result)
    }

    test("retains the legacy slow test constructor with a default job name") {
        val constructor = SlowTest::class.java.getConstructor(string, string, string, Float::class.javaObjectType, string, int, defaultConstructorMarker)
        val result = constructor.newInstance("generatesReport", "ReportTest", "ReportTest.kt", 2.5f, "ignored", 0b10000, null)

        assertEquals(SlowTest("generatesReport", "ReportTest", "ReportTest.kt", 2.5f, failedRuns = 0), result)
    }

    test("preserves failed test metrics through the legacy JVM copy with default arguments") {
        val original = FailedTest("addsNumbers", "CalculatorTest", "CalculatorTest.kt", 1L, 2L, "test", 0.1, true, "junit")
        val type = FailedTest::class.java
        val copy = type.getMethod("copy\$default", type, string, string, string, long, long, string, int, Any::class.java)
        val result = copy.invoke(null, original, null, null, null, 0L, 0L, null, 0b111111, null)

        assertEquals(original, result)
    }

    test("retains the extended slow test JVM constructor, float accessors, and default copy") {
        val type = SlowTest::class.java
        val float = Float::class.javaObjectType
        val boolean = Boolean::class.javaPrimitiveType!!
        val parameters = arrayOf(string, string, string, float, string, long, long, boolean, string)
        val constructor = type.getConstructor(*parameters, int, defaultConstructorMarker)
        val original = constructor.newInstance("generatesReport", null, null, 2.5f, null, 0L, 0L, false, null, 0b111110000, null)
        val copy = type.getMethod("copy\$default", type, *parameters, int, Any::class.java)
        val result = copy.invoke(null, original, null, null, null, null, null, 0L, 0L, false, null, 0b111111111, null)

        assertEquals(Float::class.javaObjectType, type.getMethod("getP95Duration").returnType)
        assertEquals(2.5f, type.getMethod("getP95Duration").invoke(original))
        assertEquals(2.5f, type.getMethod("component4").invoke(original))
        assertEquals(original, result)
    }

    test("preserves slow test metrics through the legacy JVM copy with default arguments") {
        val original = SlowTest("generatesReport", "ReportTest", "ReportTest.kt", 2.5f, "test", 1L, 3L, true, "junit")
        val type = SlowTest::class.java
        val copy = type.getMethod("copy\$default", type, string, string, string, Float::class.javaObjectType, string, int, Any::class.java)
        val result = copy.invoke(null, original, null, null, null, null, null, 0b11111, null)

        assertEquals(original, result)
    }

    val rankedTest = SlowTest("generatesReport", "ReportTest", "ReportTest.kt", 2.5f, "test", 1L, 3L, true, "junit")

    test("preserves slow test destructuring order and string representation") {
        val (name, className, file, duration, job, failed, total, flaky, source) = rankedTest

        assertEquals("generatesReport", name)
        assertEquals("ReportTest", className)
        assertEquals("ReportTest.kt", file)
        assertEquals(2.5f, duration)
        assertEquals("test", job)
        assertEquals(1L, failed)
        assertEquals(3L, total)
        assertEquals(true, flaky)
        assertEquals("junit", source)
        assertEquals(
            "SlowTest(testName=generatesReport, className=ReportTest, file=ReportTest.kt, p95Duration=2.5, " +
                "jobName=test, failedRuns=1, totalRuns=3, flaky=true, source=junit)",
            rankedTest.toString()
        )
    }

    test("preserves slow test equality and hash codes") {
        val copy = rankedTest.copy()
        assertEquals(rankedTest, rankedTest)
        assertEquals(rankedTest, copy)
        assertEquals(rankedTest.hashCode(), copy.hashCode())
        assertNotEquals(rankedTest, "generatesReport")
        listOf(
            rankedTest.copy(testName = "exportsReport"),
            rankedTest.copy(className = null),
            rankedTest.copy(file = null),
            rankedTest.copy(p95Duration = null),
            rankedTest.copy(jobName = null),
            rankedTest.copy(failedRuns = 2L),
            rankedTest.copy(totalRuns = 4L),
            rankedTest.copy(flaky = false),
            rankedTest.copy(source = null)
        ).forEach { assertNotEquals(rankedTest, it) }
    }

    test("preserves nullable durations when constructing and copying slow tests") {
        val withoutDuration = SlowTest("generatesReport", null, null, p95Duration = null)
        val copy = withoutDuration.copy(p95Duration = null, source = null)

        assertNull(copy.p95Duration)
        assertNull(copy.p95DurationDouble)
        assertEquals(withoutDuration, copy)
        assertEquals(withoutDuration.hashCode(), copy.hashCode())
        assertEquals(2.5, copy.copy(p95Duration = 2.5f).p95DurationDouble)
    }
})
