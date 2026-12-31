package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.TestMetricsResponse
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object InsightsTestMetricsHttpSpec : Spek({
    test("defaults the new fields when using the legacy failed test constructor") {
        val failedTest = TestMetricsResponse.FailedTest("addsNumbers", "CalculatorTest", "CalculatorTest.kt", 1L, 2L, "test")

        assertAll(
            { assertNull(failedTest.p95Duration) },
            { assertFalse(failedTest.flaky) },
            { assertNull(failedTest.source) }
        )
    }

    test("defaults the new fields when using the legacy slow test constructor") {
        val slowTest = TestMetricsResponse.SlowTest("generatesReport", "ReportTest", "ReportTest.kt", 2.5f, "test")

        assertAll(
            { assertEquals(0L, slowTest.failedRuns) },
            { assertEquals(0L, slowTest.totalRuns) },
            { assertFalse(slowTest.flaky) },
            { assertNull(slowTest.source) }
        )
    }

    test("preserves ranked test metrics, nullable values, and 64-bit counts") {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """
                {
                  "average_test_count": 2,
                  "most_failed_tests": [{
                    "classname": "CalculatorTest",
                    "test_name": "addsNumbers",
                    "file": "CalculatorTest.kt",
                    "failed_runs": 1,
                    "total_runs": 2,
                    "p95_duration": 0.123456789,
                    "flaky": true,
                    "source": "junit",
                    "job_name": "test"
                  }, {
                    "classname": null,
                    "test_name": "subtractsNumbers",
                    "file": "CalculatorTest.kt",
                    "failed_runs": 1,
                    "total_runs": 2,
                    "flaky": false,
                    "job_name": "test-linux"
                  }, {
                    "classname": null,
                    "test_name": "subtractsNumbers",
                    "file": "CalculatorTest.kt",
                    "failed_runs": 1,
                    "total_runs": 2,
                    "p95_duration": 0,
                    "flaky": false,
                    "source": null,
                    "job_name": "test-windows"
                  }, {
                    "test_name": "explicitNullDuration",
                    "failed_runs": 0,
                    "total_runs": 0,
                    "p95_duration": null
                  }],
                  "most_failed_tests_extra": 2147483648,
                  "slowest_tests": [{
                    "classname": "CalculatorTest",
                    "test_name": "addsNumbers",
                    "file": "CalculatorTest.kt",
                    "failed_runs": 0,
                    "total_runs": 2,
                    "p95_duration": 0.123456789,
                    "flaky": false,
                    "source": "junit",
                    "job_name": "test"
                  }, {
                    "classname": null,
                    "test_name": "exportsReport",
                    "file": "ReportTest.kt",
                    "failed_runs": 1,
                    "total_runs": 3,
                    "p95_duration": null,
                    "flaky": true,
                    "source": null,
                    "job_name": "test-linux"
                  }, {
                    "classname": null,
                    "test_name": "exportsReport",
                    "file": "ReportTest.kt",
                    "failed_runs": 0,
                    "total_runs": 1,
                    "p95_duration": 0,
                    "flaky": false,
                    "job_name": "test-windows"
                  }, {
                    "test_name": "missingDuration",
                    "failed_runs": 0,
                    "total_runs": 0
                  }],
                  "slowest_tests_extra": 2147483649,
                  "total_test_runs": 4,
                  "test_runs": [{
                    "pipeline_number": 1,
                    "workflow_id": "e37d2cf0-626c-42d8-82cc-eedf7d3ae1a7",
                    "success_rate": 0.5,
                    "test_counts": {"error": 0, "failure": 1, "skipped": 0, "success": 1, "total": 2}
                  }]
                }
            """.trimIndent()))
            val response = CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
                .getProjectWorkflowTestMetrics("gh/example/project", "ci")
                .blockingSingle()

            val failedTests = response.mostFailedTests
            val slowTests = response.slowestTests
            val expectedJobs = listOf("test", "test-linux", "test-windows", null)
            val failedCopy = failedTests.first().copy(jobName = "copy")
            val slowCopy = slowTests.first().copy(jobName = "copy")
            assertAll(
                { assertEquals(2_147_483_648L, response.mostFailedTestsExtra) },
                { assertEquals(2_147_483_649L, response.slowestTestsExtra) },
                { assertEquals(1L, response.testRuns.single().testCounts.success) },
                { assertEquals(failedTests.first().copy(jobName = "copy", source = "junit"), failedCopy) },
                { assertEquals(slowTests.first().copy(jobName = "copy", source = "junit"), slowCopy) },
                { assertEquals(listOf("CalculatorTest", null, null, null), failedTests.map { it.className }) },
                { assertEquals(listOf("CalculatorTest", null, null, null), slowTests.map { it.className }) },
                { assertEquals(expectedJobs, failedTests.map { it.jobName }) },
                { assertEquals(expectedJobs, slowTests.map { it.jobName }) },
                { assertEquals(listOf(1L, 1L, 1L, 0L), failedTests.map { it.failedRuns }) },
                { assertEquals(listOf(0L, 1L, 0L, 0L), slowTests.map { it.failedRuns }) },
                { assertEquals(listOf(2L, 2L, 2L, 0L), failedTests.map { it.totalRuns }) },
                { assertEquals(listOf(2L, 3L, 1L, 0L), slowTests.map { it.totalRuns }) },
                { assertEquals(listOf(0.123456789, null, 0.0, null), failedTests.map { it.p95Duration }) },
                { assertEquals(listOf(0.123456789f, null, 0f, null), slowTests.map { it.p95Duration }) },
                { assertEquals(failedTests.first().testName, slowTests.first().testName) },
                { assertEquals(failedTests.map { it.p95DurationDouble }, slowTests.map { it.p95DurationDouble }) },
                { assertEquals(0.123456789, slowCopy.p95DurationDouble) },
                { assertEquals(0.123456789, slowTests.first().copy(source = null).p95DurationDouble) },
                { assertEquals(0.25, slowTests.first().copy(p95Duration = 0.25f).p95DurationDouble) },
                { assertNull(slowTests.first().copy(p95Duration = null).p95DurationDouble) },
                { assertEquals(listOf(true, false, false, false), failedTests.map { it.flaky }) },
                { assertEquals(listOf(false, true, false, false), slowTests.map { it.flaky }) },
                { assertEquals(listOf("junit", null, null, null), failedTests.map { it.source }) },
                { assertEquals(listOf("junit", null, null, null), slowTests.map { it.source }) }
            )
        }
    }
})
