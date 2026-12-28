package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.*
import com.github.unhappychoice.circleci.v2.response.*
import io.reactivex.rxjava3.observers.TestObserver
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.TestScheduler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek

object CircleCIAPIClientV2Spec : Spek({
    lateinit var client: CircleCIAPIClientV2
    val projectSlug = "gh/unhappychoice/circleci"

    group("CircleCIAPIClientV2") {
        beforeEachTest {
            client = MockCircleCIAPIClientV2()
            RxJavaPlugins.onComputationScheduler(TestScheduler())
            RxJavaPlugins.onIoScheduler(TestScheduler())
            RxJavaPlugins.onNewThreadScheduler(TestScheduler())
        }

        // User endpoints (3)
        group("User") {
            test("#getMe() should return response") {
                val subscriber = client.getMe().test()
                assertTrue(subscriber.isFinished())

                val user = subscriber.values().first()
                expectNotNull(user)
            }

            test("#getUser() should return response") {
                val subscriber = client.getUser("user-id").test()
                assertTrue(subscriber.isFinished())

                val user = subscriber.values().first()
                expectNotNull(user)
            }

            test("#getCollaborations() should return response") {
                val subscriber = client.getCollaborations().test()
                assertTrue(subscriber.isFinished())

                val collaborations = subscriber.values().first()
                assertTrue(collaborations.isNotEmpty())
                expectNotNull(collaborations.first())
            }
        }

        // Context endpoints (4)
        group("Context") {
            test("#getContext() should return response") {
                val subscriber = client.getContext("context-id").test()
                assertTrue(subscriber.isFinished())

                val context = subscriber.values().first()
                expectNotNull(context)
            }

            test("#listContexts() should return response") {
                val subscriber = client.listContexts("owner-id", null, "account", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createContext() should return response") {
                val request = CreateContextRequest(name = "name", owner = CreateContextRequest.Owner(id = "id"))
                val subscriber = client.createContext(request).test()
                assertTrue(subscriber.isFinished())

                val context = subscriber.values().first()
                expectNotNull(context)
            }

            test("#listEnvironmentVariablesFromContext() should return response") {
                val subscriber = client.listEnvironmentVariablesFromContext("context-id", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }
        }

        // Deploy endpoints (5)
        group("Deploy") {
            test("#listComponents() should return response") {
                val subscriber = client.listComponents("org-id", 25).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getComponent() should return response") {
                val subscriber = client.getComponent("component-id").test()
                assertTrue(subscriber.isFinished())

                val component = subscriber.values().first()
                expectNotNull(component)
            }

            test("#listComponentVersions() should return response") {
                val subscriber = client.listComponentVersions("component-id", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#listEnvironments() should return response") {
                val subscriber = client.listEnvironments("org-id", 25).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getEnvironment() should return response") {
                val subscriber = client.getEnvironment("environment-id").test()
                assertTrue(subscriber.isFinished())

                val env = subscriber.values().first()
                expectNotNull(env)
            }
        }

        // Insights endpoints (10)
        group("Insights") {
            test("#getAllInsightsBranches() should return response") {
                val subscriber = client.getAllInsightsBranches(projectSlug, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.orgId)
                assertNotNull(response.projectId)
                assertTrue(response.branches.isNotEmpty())
                assertEquals(response.orgId, response.org_id)
                assertEquals(response.projectId, response.project_id)
                val copied = response.copy(org_id = "other-org", project_id = null)
                assertEquals("other-org", copied.orgId)
                assertNull(copied.projectId)
            }

            test("#getFlakyTests() should return response") {
                val subscriber = client.getFlakyTests(projectSlug).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.`flaky-tests`.isNotEmpty())
                expectNotNull(response.`flaky-tests`.first())
            }

            test("#getJobTimeseries() should return response") {
                val subscriber = client.getJobTimeseries(projectSlug, "workflow", null, null, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getOrgSummaryData() should return response") {
                val subscriber = client.getOrgSummaryData("org-slug", null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.orgData)
                expectNotNull(response.orgData)
                assertTrue(response.orgProjectData.isNotEmpty())
                expectNotNull(response.orgProjectData.first())
                assertFalse(response.allProjects.isNullOrEmpty())
            }

            test("#getProjectWorkflowsPageData() should return response") {
                val subscriber = client.getProjectWorkflowsPageData(projectSlug, null, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.orgId)
                assertNotNull(response.projectId)
                expectNotNull(requireNotNull(response.projectData))
                expectNotNull(requireNotNull(response.projectWorkflowData).first())
                expectNotNull(requireNotNull(response.projectWorkflowBranchData).first())
                assertFalse(response.allBranches.isNullOrEmpty())
                assertFalse(response.allWorkflows.isNullOrEmpty())
            }

            test("#getProjectWorkflowJobMetrics() should return response") {
                val subscriber = client.getProjectWorkflowJobMetrics(projectSlug, "workflow", null, null, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("a custom client delegates a null job name to the original metrics method") {
                val metrics = client.getProjectWorkflowJobMetrics(projectSlug, "workflow").blockingSingle()

                client.getProjectWorkflowJobMetrics(projectSlug, "workflow", jobName = null).test()
                    .assertResult(metrics)
            }

            test("a custom client emits an unsupported error for a job name filter") {
                client.getProjectWorkflowJobMetrics(projectSlug, "workflow", jobName = "lint").test()
                    .assertFailure(UnsupportedOperationException::class.java)
                    .assertError { it.message == "This client does not support filtering job metrics by job name" }
            }

            test("#getProjectWorkflowMetrics() should return response") {
                val subscriber = client.getProjectWorkflowMetrics(projectSlug, null, null, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getProjectWorkflowRuns() should return response") {
                val subscriber = client.getProjectWorkflowRuns(projectSlug, "workflow", null, null, null, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getProjectWorkflowTestMetrics() should return response") {
                val subscriber = client.getProjectWorkflowTestMetrics(projectSlug, "workflow", null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.averageTestCount)
                assertNotNull(response.mostFailedTestsExtra)
                assertNotNull(response.slowestTestsExtra)
                assertNotNull(response.totalTestRuns)
                assertTrue(response.mostFailedTests.isNotEmpty())
                expectNotNull(response.mostFailedTests.first())
                assertTrue(response.slowestTests.isNotEmpty())
                expectNotNull(response.slowestTests.first())
                assertTrue(response.testRuns.isNotEmpty())
                expectNotNull(response.testRuns.first())
            }

            test("#getWorkflowSummary() should return response") {
                val subscriber = client.getWorkflowSummary(projectSlug, "workflow", null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.metrics)
                expectNotNull(response.metrics)
                assertNotNull(response.trends)
                expectNotNull(response.trends)
            }
        }

        // Job endpoints (4)
        group("Job") {
            test("#cancelJob() should return response") {
                val subscriber = client.cancelJob(projectSlug, "job-number").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#cancelJobByJobId() should return response") {
                val subscriber = client.cancelJobByJobId("job-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#getJobArtifacts() should return response") {
                val subscriber = client.getJobArtifacts(projectSlug, "job-number").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getTests() should return response") {
                val subscriber = client.getTests(projectSlug, "job-number").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("a first-page-only client delegates null job result tokens to the original methods") {
                val artifacts = client.getJobArtifacts(projectSlug, "job-number").blockingSingle()
                val tests = client.getTests(projectSlug, "job-number").blockingSingle()

                client.getJobArtifacts(projectSlug, "job-number", null).test().assertResult(artifacts)
                client.getTests(projectSlug, "job-number", null).test().assertResult(tests)
            }

            test("a first-page-only client emits an unsupported error for job result tokens") {
                client.getJobArtifacts(projectSlug, "job-number", "next-page").test()
                    .assertFailure(UnsupportedOperationException::class.java)
                    .assertError { it.message == "This client does not support job artifact pagination" }
                client.getTests(projectSlug, "job-number", "next-page").test()
                    .assertFailure(UnsupportedOperationException::class.java)
                    .assertError { it.message == "This client does not support job test pagination" }
            }
        }

        // OIDC endpoints (6)
        group("OIDC") {
            test("#getOrgClaims() should return response") {
                val subscriber = client.getOrgClaims("org-id").test()
                assertTrue(subscriber.isFinished())

                val claims = subscriber.values().first()
                assertNotNull(claims.orgId)
                assertFalse(claims.audience.isNullOrEmpty())
                assertNotNull(claims.audienceUpdatedAt)
                assertNotNull(claims.ttl)
            }

            test("#patchOrgClaims() should return response") {
                val subscriber = client.patchOrgClaims("org-id", PatchClaimsRequest(ttl = "1h")).test()
                assertTrue(subscriber.isFinished())

                val claims = subscriber.values().first()
                assertNotNull(claims.orgId)
            }

            test("#deleteOrgClaims() should return response") {
                val subscriber = client.deleteOrgClaims("org-id", "ttl").test()
                assertTrue(subscriber.isFinished())

                val claims = subscriber.values().first()
                assertNotNull(claims.orgId)
            }

            test("#getProjectClaims() should return response") {
                val subscriber = client.getProjectClaims("org-id", projectSlug).test()
                assertTrue(subscriber.isFinished())

                val claims = subscriber.values().first()
                assertNotNull(claims.orgId)
                assertNotNull(claims.projectId)
            }

            test("#patchProjectClaims() should return response") {
                val subscriber = client.patchProjectClaims("org-id", projectSlug, PatchClaimsRequest(ttl = "1h")).test()
                assertTrue(subscriber.isFinished())

                val claims = subscriber.values().first()
                assertNotNull(claims.orgId)
            }

            test("#deleteProjectClaims() should return response") {
                val subscriber = client.deleteProjectClaims("org-id", projectSlug, "ttl").test()
                assertTrue(subscriber.isFinished())

                val claims = subscriber.values().first()
                assertNotNull(claims.orgId)
            }
        }

        // Organization endpoints (6)
        group("Organization") {
            test("#createOrganization() should return response") {
                val request = CreateOrganizationRequest("org-name", "github")
                val subscriber = client.createOrganization(request).test()
                assertTrue(subscriber.isFinished())

                val org = subscriber.values().first()
                expectNotNull(org)
            }

            test("#getOrganization() should return response") {
                val subscriber = client.getOrganization("org-id").test()
                assertTrue(subscriber.isFinished())

                val org = subscriber.values().first()
                expectNotNull(org)
            }

            test("#deleteOrganization() should return response") {
                val subscriber = client.deleteOrganization("org-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#listUrlOrbAllowListEntries() should return response") {
                val subscriber = client.listUrlOrbAllowListEntries("org-id", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createUrlOrbAllowListEntry() should return an acknowledgment") {
                val request = CreateURLOrbAllowListEntryRequest("namespace", "https://example.com/", "none")
                client.createUrlOrbAllowListEntry("org-id", request).test()
                    .assertResult(URLOrbAllowListEntryAcknowledgment("entry-id", "Created."))
            }

            test("#removeUrlOrbAllowListEntry() should return an acknowledgment") {
                client.removeUrlOrbAllowListEntry("org-id", "entry-id").test()
                    .assertResult(URLOrbAllowListEntryAcknowledgment("entry-id", "Removed."))
            }
        }

        // Groups endpoints (4)
        group("Groups") {
            test("#getOrganizationGroups() should return response") {
                val subscriber = client.getOrganizationGroups("org-id", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createOrganizationGroup() should return response") {
                val subscriber = client.createOrganizationGroup("org-id", CreateGroupRequest("group-name")).test()
                assertTrue(subscriber.isFinished())

                val group = subscriber.values().first()
                expectNotNull(group)
            }

            test("#getGroup() should return response") {
                val subscriber = client.getGroup("org-id", "group-id").test()
                assertTrue(subscriber.isFinished())

                val group = subscriber.values().first()
                expectNotNull(group)
            }

            test("#deleteGroup() should return response") {
                val subscriber = client.deleteGroup("org-id", "group-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }
        }

        // Usage endpoints (2)
        group("Usage") {
            test("#createUsageExport() should return response") {
                val request = CreateUsageExportRequest("2026-01-01T00:00:00Z", "2026-01-02T00:00:00Z")
                val subscriber = client.createUsageExport("org-id", request).test()
                assertTrue(subscriber.isFinished())

                val job = subscriber.values().first()
                assertNotNull(job.id)
                assertNotNull(job.state)
                assertNotNull(job.start)
                assertNotNull(job.end)
                assertNotNull(job.downloadUrls)
            }

            test("#getUsageExport() should return response") {
                val subscriber = client.getUsageExport("org-id", "job-id").test()
                assertTrue(subscriber.isFinished())

                val status = subscriber.values().first()
                assertNotNull(status.id)
                assertNotNull(status.state)
                assertNotNull(status.downloadUrls)
            }
        }

        // Policy endpoints (9)
        group("Policy") {
            test("#getDecisionLogs() should return response") {
                val subscriber = client.getDecisionLogs("owner-id", "context", null, null, null, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertEquals("PASS", response.single().decision?.status)
            }

            test("#makeDecision() should return response") {
                val request = MakeDecisionRequest("input", null)
                val subscriber = client.makeDecision("owner-id", "context", request).test()
                assertTrue(subscriber.isFinished())

                val decision = subscriber.values().first()
                assertEquals("PASS", decision.status)
            }

            test("#getDecisionSettings() should return response") {
                val subscriber = client.getDecisionSettings("owner-id", "context").test()
                assertTrue(subscriber.isFinished())

                val settings = subscriber.values().first()
                assertNotNull(settings.enabled)
            }

            test("#setDecisionSettings() should return response") {
                val subscriber = client.setDecisionSettings("owner-id", "context", PatchDecisionSettingsRequest(true)).test()
                assertTrue(subscriber.isFinished())

                val settings = subscriber.values().first()
                assertNotNull(settings.enabled)
            }

            test("#getDecisionLog() should return response") {
                val subscriber = client.getDecisionLog("owner-id", "context", "decision-id").test()
                assertTrue(subscriber.isFinished())

                val log = subscriber.values().first()
                assertNotNull(log.id)
                assertNotNull(log.createdAt)
                assertEquals("PASS", log.decision?.status)
                assertNotNull(log.metadata)
                assertNotNull(log.policies)
                assertNotNull(log.timeTakenMs)
            }

            test("#getDecisionLogPolicyBundle() should return response") {
                val subscriber = client.getDecisionLogPolicyBundle("owner-id", "context", "decision-id").test()
                assertTrue(subscriber.isFinished())

                val bundle = subscriber.values().first()
                assertEquals("policy-name", bundle.getValue("policy-name").single().name)
            }

            test("#getPolicyBundle() should return response") {
                val subscriber = client.getPolicyBundle("owner-id", "context").test()
                assertTrue(subscriber.isFinished())

                val bundle = subscriber.values().first()
                assertEquals("policy-name", bundle.getValue("policy-name").single().name)
            }

            test("#getPolicyDocument() should return response") {
                val subscriber = client.getPolicyDocument("owner-id", "context", "policy-name").test()
                assertTrue(subscriber.isFinished())

                val policy = subscriber.values().first()
                assertNotNull(policy.name)
                assertNotNull(policy.content)
            }
        }

        // Pipeline endpoints (11)
        group("Pipeline") {
            test("#listPipelines() should return response") {
                val subscriber = client.listPipelines("org-slug", null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#continuePipeline() should return response") {
                val request = ContinuePipelineRequest("key", "config", mapOf())
                val subscriber = client.continuePipeline(request).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#getPipelineById() should return response") {
                val subscriber = client.getPipelineById("pipeline-id").test()
                assertTrue(subscriber.isFinished())

                val pipeline = subscriber.values().first()
                expectNotNull(pipeline)
            }

            test("#getPipelineConfigById() should return response") {
                val subscriber = client.getPipelineConfigById("pipeline-id").test()
                assertTrue(subscriber.isFinished())

                val config = subscriber.values().first()
                assertNotNull(config.source)
                assertNotNull(config.compiled)
                assertNotNull(config.setupConfig)
                assertNotNull(config.compiledSetupConfig)
            }

            test("#getPipelineWorkflows() should return response") {
                val subscriber = client.getPipelineWorkflows("pipeline-id", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#getProjectPipelines() should return response") {
                val subscriber = client.getProjectPipelines(projectSlug, null, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
            }

            test("#getMyProjectPipelines() should return response") {
                val subscriber = client.getMyProjectPipelines(projectSlug, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
            }

            test("#triggerNewPipeline() should return response") {
                val request = TriggerNewPipelineRequest(branch = "main")
                val subscriber = client.triggerNewPipeline(projectSlug, request).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.id)
                assertNotNull(response.number)
                assertNotNull(response.state)
                assertNotNull(response.createdAt)
            }

            test("#triggerPipelineRun() should return the created pipeline") {
                val request = TriggerPipelineRunRequest(definitionId = "definition-id")
                client.triggerPipelineRun("gh", "unhappychoice", "circleci", request).test()
                    .assertResult(PipelineRunResult.Created("pipeline-id"))
            }

            test("#getPipelineByNumber() should return response") {
                val subscriber = client.getPipelineByNumber(projectSlug, 1).test()
                assertTrue(subscriber.isFinished())

                val pipeline = subscriber.values().first()
                expectNotNull(pipeline)
            }

            test("#getPipelineValuesById() should return response") {
                val subscriber = client.getPipelineValuesById("pipeline-id").test()
                assertTrue(subscriber.isFinished())

                val values = subscriber.values().first()
                assertNotNull(values.values)
            }
        }

        // Pipeline Definition endpoints (5)
        group("Pipeline Definition") {
            test("#listPipelineDefinitions() should return response") {
                val subscriber = client.listPipelineDefinitions(projectSlug, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createPipelineDefinition() should return response") {
                val request = CreatePipelineDefinitionRequest(
                    "name",
                    CreatePipelineDefinitionRequest.ConfigSource("circleci", ".circleci/config.yml"),
                    CreatePipelineDefinitionRequest.CheckoutSource("github_app", PipelineDefinitionRepository("repo-id"))
                )
                val subscriber = client.createPipelineDefinition(projectSlug, request).test()
                assertTrue(subscriber.isFinished())

                val definition = subscriber.values().first()
                expectNotNull(definition)
            }

            test("#getPipelineDefinition() should return response") {
                val subscriber = client.getPipelineDefinition(projectSlug, "definition-id").test()
                assertTrue(subscriber.isFinished())

                val definition = subscriber.values().first()
                expectNotNull(definition)
            }

            test("#updatePipelineDefinition() should return response") {
                val request = UpdatePipelineDefinitionRequest(name = "name")
                val subscriber = client.updatePipelineDefinition(projectSlug, "definition-id", request).test()
                assertTrue(subscriber.isFinished())

                val definition = subscriber.values().first()
                expectNotNull(definition)
            }

            test("#deletePipelineDefinition() should return response") {
                val subscriber = client.deletePipelineDefinition(projectSlug, "definition-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }
        }

        // Project endpoints (14)
        group("Project") {
            test("#getProjectBySlug() should return response") {
                val subscriber = client.getProjectBySlug(projectSlug).test()
                assertTrue(subscriber.isFinished())

                val project = subscriber.values().first()
                expectNotNull(project)
            }

            test("#createProject() should return response") {
                val request = CreateProjectRequest("vcs")
                val subscriber = client.createProject("provider/org", request).test()
                assertTrue(subscriber.isFinished())

                val project = subscriber.values().first()
                expectNotNull(project)
            }

            test("#createProjectInOrg() should return response") {
                val request = CreateProjectRequest("vcs")
                val subscriber = client.createProjectInOrg("org-id", request).test()
                assertTrue(subscriber.isFinished())

                val project = subscriber.values().first()
                expectNotNull(project)
            }

            test("#deleteProjectBySlug() should return response") {
                val subscriber = client.deleteProjectBySlug(projectSlug).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#getProjectCheckoutKeys() should return response") {
                val subscriber = client.getProjectCheckoutKeys(projectSlug).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.items)
                assertTrue(response.items!!.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("a first-page-only client preserves the digest and results for null project tokens") {
                val keys = client.getProjectCheckoutKeys(projectSlug, "sha256").blockingSingle()
                val variables = client.getProjectEnvironmentVariables(projectSlug).blockingSingle()

                client.getProjectCheckoutKeys(projectSlug, "sha256", null).test().assertResult(keys)
                client.getProjectEnvironmentVariables(projectSlug, null).test().assertResult(variables)
            }

            test("a first-page-only client rejects project continuation tokens") {
                val keys = client.getProjectCheckoutKeys(projectSlug, "sha256").blockingSingle()
                val variables = client.getProjectEnvironmentVariables(projectSlug).blockingSingle()

                client.getProjectCheckoutKeys(projectSlug, "sha256", keys.nextPageToken).test()
                    .assertFailure(UnsupportedOperationException::class.java)
                client.getProjectEnvironmentVariables(projectSlug, variables.nextPageToken).test()
                    .assertFailure(UnsupportedOperationException::class.java)
            }

            test("#createProjectCheckoutKey() should return response") {
                val request = CreateCheckoutKeyRequest("deploy-key")
                val subscriber = client.createProjectCheckoutKey(projectSlug, request).test()
                assertTrue(subscriber.isFinished())

                val key = subscriber.values().first()
                expectNotNull(key)
            }

            test("#getProjectCheckoutKey() should return response") {
                val subscriber = client.getProjectCheckoutKey(projectSlug, "fingerprint").test()
                assertTrue(subscriber.isFinished())

                val key = subscriber.values().first()
                expectNotNull(key)
            }

            test("#deleteProjectCheckoutKey() should return response") {
                val subscriber = client.deleteProjectCheckoutKey(projectSlug, "fingerprint").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#getProjectEnvironmentVariables() should return response") {
                val subscriber = client.getProjectEnvironmentVariables(projectSlug).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createProjectEnvironmentVariable() should return response") {
                val request = CreateEnvVarRequest(name = "name", value = "value")
                val subscriber = client.createProjectEnvironmentVariable(projectSlug, request).test()
                assertTrue(subscriber.isFinished())

                val envVar = subscriber.values().first()
                expectNotNull(envVar)
            }

            test("#getProjectEnvironmentVariable() should return response") {
                val subscriber = client.getProjectEnvironmentVariable(projectSlug, "VAR").test()
                assertTrue(subscriber.isFinished())

                val envVar = subscriber.values().first()
                expectNotNull(envVar)
            }

            test("#deleteProjectEnvironmentVariable() should return response") {
                val subscriber = client.deleteProjectEnvironmentVariable(projectSlug, "VAR").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#getProjectSettings() should return response") {
                val subscriber = client.getProjectSettings("github", "org", "project").test()
                assertTrue(subscriber.isFinished())

                val settings = subscriber.values().first()
                expectNotNull(settings)
            }

            test("#patchProjectSettings() should return response") {
                val advancedSettings = PatchProjectSettingsRequest.AdvancedSettings(
                    autocancelBuilds = true,
                    buildForkPrs = true,
                    buildPrsOnly = false,
                    disableSsh = false,
                    forksReceiveSecretEnvVars = false,
                    oss = false,
                    setGithubStatus = true,
                    setupWorkflows = false,
                    writeSettingsRequiresAdmin = true,
                    prOnlyBranchOverrides = listOf("main")
                )
                val request = PatchProjectSettingsRequest(advancedSettings)
                val subscriber = client.patchProjectSettings("github", "org", "project", request).test()
                assertTrue(subscriber.isFinished())

                val settings = subscriber.values().first()
                expectNotNull(settings)
            }
        }

        // Rollback endpoint (1)
        group("Rollback") {
            test("#rollbackProject() should return response") {
                val request = RollbackProjectRequest("production", "frontend", "1.1.0", "1.0.0")
                val subscriber = client.rollbackProject(projectSlug, request).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.id)
                assertEquals("PIPELINE", response.rollbackType)
            }
        }

        // Schedule endpoints (5)
        group("Schedule") {
            test("#getProjectSchedules() should return response") {
                val subscriber = client.getProjectSchedules(projectSlug, null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createSchedule() should return response") {
                val params = CreateScheduleParameters(
                    name = "name",
                    timetable = CreateScheduleTimetable(1, listOf(9), daysOfWeek = listOf("MON")),
                    attributionActor = ScheduleAttributionActor.CURRENT,
                    parameters = mapOf("branch" to "main")
                )
                val subscriber = client.createSchedule(projectSlug, params).test()
                assertTrue(subscriber.isFinished())

                val schedule = subscriber.values().first()
                expectNotNull(schedule)
            }

            test("#getScheduleById() should return response") {
                val subscriber = client.getScheduleById("schedule-id").test()
                assertTrue(subscriber.isFinished())

                val schedule = subscriber.values().first()
                expectNotNull(schedule)
            }

            test("#updateSchedule() should return response") {
                val params = UpdateScheduleParameters(name = "name", description = "description")
                val subscriber = client.updateSchedule("schedule-id", params).test()
                assertTrue(subscriber.isFinished())

                val schedule = subscriber.values().first()
                expectNotNull(schedule)
            }

            test("#deleteSchedule() should return response") {
                val subscriber = client.deleteSchedule("schedule-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }
        }

        // Trigger endpoints (5)
        group("Trigger") {
            test("#listPipelineDefinitionTriggers() should return response") {
                val subscriber = client.listPipelineDefinitionTriggers(projectSlug, "definition-id", null).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createTrigger() should return response") {
                val source = CreateTriggerRequest.EventSource("github_app", repo = CreateTriggerRequest.EventSource.Repo("repo-id"))
                val request = CreateTriggerRequest(source)
                val subscriber = client.createTrigger(projectSlug, "definition-id", request).test()
                assertTrue(subscriber.isFinished())

                val trigger = subscriber.values().first()
                expectNotNull(trigger)
            }

            test("#getTrigger() should return response") {
                val subscriber = client.getTrigger("project-id", "trigger-id").test()
                assertTrue(subscriber.isFinished())

                val trigger = subscriber.values().first()
                expectNotNull(trigger)
            }

            test("#updateTrigger() should return response") {
                val request = UpdateTriggerRequest(disabled = true)
                val subscriber = client.updateTrigger("project-id", "trigger-id", request).test()
                assertTrue(subscriber.isFinished())

                val trigger = subscriber.values().first()
                expectNotNull(trigger)
            }

            test("#deleteTrigger() should return response") {
                val subscriber = client.deleteTrigger("project-id", "trigger-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }
        }

        // Webhook endpoints (5)
        group("Webhook") {
            test("#getWebhooks() should return response") {
                val subscriber = client.getWebhooks("project-id", "project").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#createWebhook() should return response") {
                val request = CreateWebhookRequest(
                    "name", "https://example.com/webhook", "secret",
                    WebhookScopeRequest("project", "project-id"), listOf("workflow-completed")
                )
                val subscriber = client.createWebhook(request).test()
                assertTrue(subscriber.isFinished())

                val webhook = subscriber.values().first()
                expectNotNull(webhook)
            }

            test("#getWebhookById() should return response") {
                val subscriber = client.getWebhookById("webhook-id").test()
                assertTrue(subscriber.isFinished())

                val webhook = subscriber.values().first()
                expectNotNull(webhook)
            }

            test("#updateWebhook() should return response") {
                val request = UpdateWebhookRequest("name", "https://example.com/webhook", "secret", listOf("workflow-completed"))
                val subscriber = client.updateWebhook("webhook-id", request).test()
                assertTrue(subscriber.isFinished())

                val webhook = subscriber.values().first()
                expectNotNull(webhook)
            }

            test("#deleteWebhook() should return response") {
                val subscriber = client.deleteWebhook("webhook-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }
        }

        // Workflow endpoints (5)
        group("Workflow") {
            test("#getWorkflowById() should return response") {
                val subscriber = client.getWorkflowById("workflow-id").test()
                assertTrue(subscriber.isFinished())

                val workflow = subscriber.values().first()
                expectNotNull(workflow)
            }

            test("#getWorkflowJobs() should return response") {
                val subscriber = client.getWorkflowJobs("workflow-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertTrue(response.items.isNotEmpty())
                assertNotNull(response.nextPageToken)
                expectNotNull(response.items.first())
            }

            test("#cancelWorkflow() should return response") {
                val subscriber = client.cancelWorkflow("workflow-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }

            test("#rerunWorkflow() should return response") {
                val request = RerunWorkflowRequest()
                val subscriber = client.rerunWorkflow("workflow-id", request).test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.workflowId)
            }

            test("#approveJob() should return response") {
                val subscriber = client.approveJob("workflow-id", "approval-request-id").test()
                assertTrue(subscriber.isFinished())

                val response = subscriber.values().first()
                assertNotNull(response.message)
            }
        }
    }
})

private fun <T : Any> TestObserver<T>.isFinished(): Boolean {
    assertNoErrors()
    assertComplete()
    return true
}

// User types
private fun expectNotNull(user: User) {
    assertNotNull(user.id)
    assertNotNull(user.login)
    assertNotNull(user.name)
}

private fun expectNotNull(collaboration: Collaboration) {
    assertNotNull(collaboration.id)
    assertNotNull(collaboration.vcsType)
    assertNotNull(collaboration.name)
    assertNotNull(collaboration.avatarUrl)
    assertNotNull(collaboration.slug)
}

// Context types
private fun expectNotNull(context: Context) {
    assertNotNull(context.id)
    assertNotNull(context.name)
    assertNotNull(context.createdAt)
}

private fun expectNotNull(envVar: EnvironmentVariable) {
    assertNotNull(envVar.variable)
    assertNotNull(envVar.createdAt)
    assertNotNull(envVar.updatedAt)
    assertNotNull(envVar.contextId)
}

// Deploy types
private fun expectNotNull(component: Component) {
    assertNotNull(component.id)
    assertNotNull(component.name)
    assertNotNull(component.projectId)
    assertNotNull(component.createdAt)
    assertNotNull(component.updatedAt)
}

private fun expectNotNull(componentVersion: ComponentVersion) {
    assertNotNull(componentVersion.name)
    assertNotNull(componentVersion.environmentId)
    assertNotNull(componentVersion.lastDeployedAt)
}

private fun expectNotNull(env: DeployEnvironment) {
    assertNotNull(env.id)
    assertNotNull(env.name)
    assertNotNull(env.organizationId)
    assertNotNull(env.createdAt)
    assertNotNull(env.updatedAt)
}

// Job types
private fun expectNotNull(artifact: Artifact) {
    assertNotNull(artifact.path)
    assertNotNull(artifact.url)
    assertNotNull(artifact.nodeIndex)
}

private fun expectNotNull(job: Job) {
    assertNotNull(job.id)
    assertNotNull(job.name)
    assertNotNull(job.type)
    assertNotNull(job.status)
    assertNotNull(job.startedAt)
    assertNotNull(job.stoppedAt)
    assertNotNull(job.approvalRequestId)
    assertNotNull(job.dependencies)
}

// Organization types
private fun expectNotNull(org: Organization) {
    assertNotNull(org.id)
    assertNotNull(org.name)
    assertNotNull(org.slug)
    assertNotNull(org.vcsType)
}

private fun expectNotNull(entry: URLOrbAllowListEntry) {
    assertNotNull(entry.id)
    assertNotNull(entry.name)
    assertNotNull(entry.prefix)
    assertNotNull(entry.auth)
}

// Group types
private fun expectNotNull(group: Group) {
    assertNotNull(group.id)
    assertNotNull(group.name)
    assertNotNull(group.organizationId)
}

// Pipeline types
private fun expectNotNull(pipeline: Pipeline) {
    assertNotNull(pipeline.id)
    assertNotNull(pipeline.errors)
    pipeline.errors.forEach { expectNotNull(it) }
    assertNotNull(pipeline.projectSlug)
    assertNotNull(pipeline.updatedAt)
    assertNotNull(pipeline.number)
    assertNotNull(pipeline.triggerParameters)
    assertNotNull(pipeline.state)
    assertNotNull(pipeline.createdAt)
    assertNotNull(pipeline.trigger)
    expectNotNull(pipeline.trigger)
    pipeline.vcs?.let { expectNotNull(it) }
}

private fun expectNotNull(error: Pipeline.PipelineError) {
    assertNotNull(error.type)
    assertNotNull(error.message)
}

private fun expectNotNull(trigger: Pipeline.Trigger) {
    assertNotNull(trigger.type)
    assertNotNull(trigger.receivedAt)
    assertNotNull(trigger.actor)
    expectNotNull(trigger.actor)
}

private fun expectNotNull(actor: Pipeline.Trigger.Actor) {
    assertNotNull(actor.login)
    assertNotNull(actor.avatarUrl)
}

private fun expectNotNull(vcs: Pipeline.Vcs) {
    assertNotNull(vcs.providerName)
    assertNotNull(vcs.targetRepositoryUrl)
    assertNotNull(vcs.branch)
    assertNotNull(vcs.reviewId)
    assertNotNull(vcs.reviewUrl)
    assertNotNull(vcs.revision)
    assertNotNull(vcs.tag)
    vcs.commit?.let { expectNotNull(it) }
    assertNotNull(vcs.originRepositoryUrl)
}

private fun expectNotNull(commit: Pipeline.Vcs.Commit) {
    assertNotNull(commit.subject)
    assertNotNull(commit.body)
}

private fun expectNotNull(definition: PipelineDefinition) {
    assertNotNull(definition.id)
    assertNotNull(definition.projectId)
    assertNotNull(definition.name)
    assertNotNull(definition.createdAt)
    assertNotNull(definition.updatedAt)
    assertNotNull(definition.definition)
}

// Project types
private fun expectNotNull(project: Project) {
    assertNotNull(project.slug)
    assertNotNull(project.name)
    assertNotNull(project.id)
    assertNotNull(project.organizationName)
    assertNotNull(project.organizationSlug)
    assertNotNull(project.organizationId)
    assertNotNull(project.vcsInfo)
    assertNotNull(project.vcsInfo.vcsUrl)
    assertNotNull(project.vcsInfo.provider)
    assertNotNull(project.vcsInfo.defaultBranch)
}

private fun expectNotNull(checkoutKey: CheckoutKey) {
    assertNotNull(checkoutKey.publicKey)
    assertNotNull(checkoutKey.type)
    assertNotNull(checkoutKey.fingerprint)
    assertNotNull(checkoutKey.preferred)
    assertNotNull(checkoutKey.createdAt)
}

private fun expectNotNull(envVar: ProjectEnvironmentVariable) {
    assertNotNull(envVar.name)
    assertNotNull(envVar.value)
}

private fun expectNotNull(settings: ProjectSettings) {
    val advanced = requireNotNull(settings.advanced)
    assertNotNull(advanced.autocancelBuilds)
    assertNotNull(advanced.buildForkPrs)
    assertNotNull(advanced.buildPrsOnly)
    assertNotNull(advanced.disableSsh)
    assertNotNull(advanced.forksReceiveSecretEnvVars)
    assertNotNull(advanced.oss)
    assertNotNull(advanced.setGithubStatus)
    assertNotNull(advanced.setupWorkflows)
    assertNotNull(advanced.writeSettingsRequiresAdmin)
    assertNotNull(advanced.prOnlyBranchOverrides)
}

// Schedule types
private fun expectNotNull(schedule: Schedule) {
    assertNotNull(schedule.id)
    assertNotNull(schedule.description)
    assertNotNull(schedule.name)
    assertNotNull(schedule.createdAt)
    assertNotNull(schedule.updatedAt)
    assertNotNull(schedule.projectSlug)
    assertNotNull(schedule.parameters)
    assertNotNull(schedule.actor)
    expectNotNull(schedule.actor)
    assertTrue(schedule.timetable.hoursOfDay.isNotEmpty())
}

private fun expectNotNull(actor: Actor) {
    assertNotNull(actor.id)
    assertNotNull(actor.login)
    assertNotNull(actor.name)
}

// Trigger types
private fun expectNotNull(trigger: Trigger) {
    assertNotNull(trigger.id)
    assertNotNull(trigger.eventName)
    assertNotNull(trigger.eventSource?.provider)
}

// Webhook types
private fun expectNotNull(webhook: Webhook) {
    assertNotNull(webhook.id)
    assertNotNull(webhook.name)
    assertNotNull(webhook.url)
    assertNotNull(webhook.createdAt)
    assertNotNull(webhook.updatedAt)
    assertNotNull(webhook.signingSecret)
    assertNotNull(webhook.scope)
    expectNotNull(webhook.scope)
    assertTrue(webhook.events.isNotEmpty())
}

private fun expectNotNull(scope: WebhookScope) {
    assertNotNull(scope.type)
    assertNotNull(scope.id)
}

// Workflow types
private fun expectNotNull(workflow: Workflow) {
    assertNotNull(workflow.id)
    assertNotNull(workflow.name)
    assertNotNull(workflow.projectSlug)
    assertNotNull(workflow.status)
    assertNotNull(workflow.createdAt)
    assertNotNull(workflow.stoppedAt)
    assertNotNull(workflow.pipelineId)
    assertNotNull(workflow.pipelineNumber)
    assertNotNull(workflow.startedBy)
    assertNotNull(workflow.canceledBy)
    assertNotNull(workflow.erroredBy)
    assertNotNull(workflow.tag)
}

// Insights types
private fun expectNotNull(metric: WorkflowMetricsResponse.WorkflowMetric) {
    assertNotNull(metric.name)
    assertNotNull(metric.metrics)
    expectNotNull(metric.metrics)
}

private fun expectNotNull(metrics: WorkflowMetricsResponse.WorkflowMetrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.successfulRuns)
    assertNotNull(metrics.mttr)
    assertNotNull(metrics.totalCreditsUsed)
    assertNotNull(metrics.failedRuns)
    assertNotNull(metrics.successRate)
    assertNotNull(metrics.durationMetrics)
    expectNotNull(metrics.durationMetrics)
    assertNotNull(metrics.totalRecoveries)
    assertNotNull(metrics.throughput)
}

private fun expectNotNull(item: WorkflowRunsResponse.WorkflowRunItem) {
    assertNotNull(item.id)
    assertNotNull(item.branch)
    assertNotNull(item.duration)
    assertNotNull(item.createdAt)
    assertNotNull(item.stoppedAt)
    assertNotNull(item.creditsUsed)
    assertNotNull(item.status)
}

private fun expectNotNull(metric: JobMetricsResponse.JobMetric) {
    assertNotNull(metric.name)
    assertNotNull(metric.metrics)
    expectNotNull(metric.metrics)
}

private fun expectNotNull(metrics: JobMetricsResponse.JobMetrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.failedRuns)
    assertNotNull(metrics.successfulRuns)
    assertNotNull(metrics.durationMetrics)
    expectNotNull(metrics.durationMetrics)
    assertNotNull(metrics.totalCreditsUsed)
    assertNotNull(metrics.successRate)
    assertNotNull(metrics.throughput)
}

private fun expectNotNull(metrics: WorkflowSummary.Metrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.failedRuns)
    assertNotNull(metrics.successfulRuns)
    assertNotNull(metrics.successRate)
    assertNotNull(metrics.throughput)
    assertNotNull(metrics.mttr)
    assertNotNull(metrics.durationMetrics)
    expectNotNull(metrics.durationMetrics)
    assertNotNull(metrics.totalCreditsUsed)
}

private fun expectNotNull(trends: WorkflowSummary.Trends) {
    assertNotNull(trends.totalRuns)
    assertNotNull(trends.failedRuns)
    assertNotNull(trends.successfulRuns)
    assertNotNull(trends.successRate)
    assertNotNull(trends.throughput)
    assertNotNull(trends.mttr)
    assertNotNull(trends.totalCreditsUsed)
}

private fun expectNotNull(duration: DurationMetrics) {
    assertNotNull(duration.min)
    assertNotNull(duration.mean)
    assertNotNull(duration.median)
    assertNotNull(duration.p95)
    assertNotNull(duration.max)
    assertNotNull(duration.standardDeviation)
}

private fun expectNotNull(test: TestMetricsResponse.FailedTest) {
    assertNotNull(test.testName)
    assertNotNull(test.className)
    assertNotNull(test.file)
    assertNotNull(test.failedRuns)
    assertNotNull(test.totalRuns)
}

private fun expectNotNull(test: TestMetricsResponse.SlowTest) {
    assertNotNull(test.testName)
    assertNotNull(test.className)
    assertNotNull(test.file)
    assertNotNull(test.p95Duration)
}

private fun expectNotNull(run: TestMetricsResponse.TestRun) {
    assertNotNull(run.pipelineNumber)
    assertNotNull(run.workflowId)
    assertNotNull(run.successRate)
    assertNotNull(run.testCounts)
    expectNotNull(run.testCounts)
}

private fun expectNotNull(counts: TestMetricsResponse.TestCounts) {
    assertNotNull(counts.error)
    assertNotNull(counts.failure)
    assertNotNull(counts.skipped)
    assertNotNull(counts.success)
    assertNotNull(counts.total)
}

private fun expectNotNull(test: TestsResponse.Test) {
    assertNotNull(test.message)
    assertNotNull(test.source)
    assertNotNull(test.runTime)
    assertNotNull(test.file)
    assertNotNull(test.result)
    assertNotNull(test.name)
    assertNotNull(test.classname)
}

private fun expectNotNull(test: FlakyTests.FlakyTest) {
    assertNotNull(test.`time-wasted`)
    assertNotNull(test.`workflow-created-at`)
    assertNotNull(test.`workflow-id`)
    assertNotNull(test.classname)
    assertNotNull(test.`pipeline-number`)
    assertNotNull(test.`workflow-name`)
    assertNotNull(test.`test-name`)
    assertNotNull(test.`job-name`)
    assertNotNull(test.`job-number`)
    assertNotNull(test.`pipeline-id`)
    assertNotNull(test.`rerun-workflow-id`)
    assertNotNull(test.`test-result`)
    assertNotNull(test.`workflow-rerun-number`)
}

private fun expectNotNull(item: JobTimeseriesResponse.JobTimeseriesItem) {
    assertNotNull(item.name)
    assertNotNull(item.minStartedAt)
    assertNotNull(item.maxEndedAt)
    assertNotNull(item.timestamp)
    assertNotNull(item.metrics)
    expectNotNull(item.metrics)
}

private fun expectNotNull(metrics: JobTimeseriesResponse.JobMetrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.failedRuns)
    assertNotNull(metrics.successfulRuns)
    assertNotNull(metrics.throughput)
    assertNotNull(metrics.medianCreditsUsed)
    assertNotNull(metrics.totalCreditsUsed)
    assertNotNull(metrics.durationMetrics)
    expectNotNull(metrics.durationMetrics)
}

private fun expectNotNull(duration: JobTimeseriesResponse.DurationMetrics) {
    assertNotNull(duration.min)
    assertNotNull(duration.median)
    assertNotNull(duration.max)
    assertNotNull(duration.p95)
    assertNotNull(duration.total)
}

private fun expectNotNull(data: OrgSummaryData.OrgData) {
    assertNotNull(data.metrics)
    expectNotNull(data.metrics)
    assertNotNull(data.trends)
    expectNotNull(data.trends)
}

private fun expectNotNull(metrics: SummaryMetrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.totalDurationSecs)
    assertNotNull(metrics.totalCreditsUsed)
    assertNotNull(metrics.successRate)
    assertNotNull(metrics.throughput)
}

private fun expectNotNull(trends: SummaryTrends) {
    assertNotNull(trends.totalRuns)
    assertNotNull(trends.totalDurationSecs)
    assertNotNull(trends.totalCreditsUsed)
    assertNotNull(trends.successRate)
    assertNotNull(trends.throughput)
}

private fun expectNotNull(data: OrgSummaryData.OrgProjectData) {
    assertNotNull(data.projectName)
    assertNotNull(data.metrics)
    expectNotNull(data.metrics)
    assertNotNull(data.trends)
    expectNotNull(data.trends)
}

private fun expectNotNull(metrics: OrgSummaryData.ProjectMetrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.totalDurationSecs)
    assertNotNull(metrics.totalCreditsUsed)
    assertNotNull(metrics.successRate)
}

private fun expectNotNull(trends: OrgSummaryData.ProjectTrends) {
    assertNotNull(trends.totalRuns)
    assertNotNull(trends.totalDurationSecs)
    assertNotNull(trends.totalCreditsUsed)
    assertNotNull(trends.successRate)
}

private fun expectNotNull(data: ProjectWorkflowsPageData.ProjectData) {
    assertNotNull(data.metrics)
    expectNotNull(data.metrics)
    assertNotNull(data.trends)
    expectNotNull(data.trends)
}

private fun expectNotNull(data: ProjectWorkflowsPageData.ProjectWorkflowData) {
    assertNotNull(data.workflowName)
    assertNotNull(data.metrics)
    expectNotNull(data.metrics)
    assertNotNull(data.trends)
    expectNotNull(data.trends)
}

private fun expectNotNull(metrics: ProjectWorkflowsPageData.WorkflowMetrics) {
    assertNotNull(metrics.totalRuns)
    assertNotNull(metrics.totalCreditsUsed)
    assertNotNull(metrics.successRate)
    assertNotNull(metrics.p95DurationSecs)
}

private fun expectNotNull(trends: ProjectWorkflowsPageData.WorkflowTrends) {
    assertNotNull(trends.totalRuns)
    assertNotNull(trends.totalCreditsUsed)
    assertNotNull(trends.successRate)
    assertNotNull(trends.p95DurationSecs)
}

private fun expectNotNull(data: ProjectWorkflowsPageData.ProjectWorkflowBranchData) {
    assertNotNull(data.workflowName)
    assertNotNull(data.branch)
    assertNotNull(data.metrics)
    expectNotNull(data.metrics)
    assertNotNull(data.trends)
    expectNotNull(data.trends)
}
