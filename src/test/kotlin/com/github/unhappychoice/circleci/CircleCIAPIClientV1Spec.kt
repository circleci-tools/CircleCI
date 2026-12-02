package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.request.*
import com.github.unhappychoice.circleci.v1.response.*
import io.reactivex.rxjava3.observers.TestObserver
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.TestScheduler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek

object CircleCIAPIClientV1Spec: Spek({
  lateinit var client: CircleCIAPIClientV1
  lateinit var client1_1: CircleCIAPIClientV1_1
  val vcsType = "github"
  val userName = "unhappychoice"
  val project = "circleci"
  val branch = "master"
  val buildNum = 1

  group("CircleCIAPIClientV1") {
    beforeEachTest {
      client = MockCircleCIAPIClientV1()
      RxJavaPlugins.onComputationScheduler(TestScheduler())
      RxJavaPlugins.onIoScheduler(TestScheduler())
      RxJavaPlugins.onNewThreadScheduler(TestScheduler())
    }

    test("#getMe() should return response") {
      val subscriber = client.getMe().test()
      assertTrue(subscriber.isFinished())

      val user = subscriber.values().first()
      expectNotNull(user)
    }

    test("#getProjects() should return response") {
      val subscriber = client.getProjects().test()
      assertTrue(subscriber.isFinished())

      val projects = subscriber.values().first()
      assertTrue(projects.isNotEmpty())

      val project = projects.first()
      expectNotNull(project)
    }

    test("#getProjectBuilds() should return response") {
      val subscriber = client.getProjectBuilds(userName, project).test()
      assertTrue(subscriber.isFinished())

      val builds = subscriber.values().first()
      assertTrue(builds.isNotEmpty())

      val build = builds.first()
      expectNotNull(build)
      val workflow = checkNotNull(build.workflows)
      assertEquals("fasdk923kdf92nds83nd83n", workflow.jobId)
      assertEquals("test", workflow.jobName)
      assertEquals("fasdk923kdf92nds83nd83n", workflow.workflowId)
      assertEquals("test-and-deploy", workflow.workflowName)
      assertEquals("fasdk923kdf92nds83nd83n", workflow.workspaceId)
    }

    test("#getBranchBuilds() should return response") {
      val subscriber = client.getBranchBuilds(userName, project, branch).test()
      assertTrue(subscriber.isFinished())

      val builds = subscriber.values().first()
      assertTrue(builds.isNotEmpty())

      val build = builds.first()
      expectNotNull(build)
    }

    test("#getRecentBuilds() should return response") {
      val subscriber = client.getRecentBuilds().test()
      assertTrue(subscriber.isFinished())

      val builds = subscriber.values().first()
      assertTrue(builds.isNotEmpty())

      val build = builds.first()
      expectNotNull(build)
    }

    test("#getBuild() should return response") {
      val subscriber = client.getBuild(userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)

      val commit = build.allCommitDetails!!.first()
      expectNotNull(commit)

      val step = build.steps!!.first()
      expectNotNull(step)

      val action = step.actions.first()
      expectNotNull(action)
    }

    test("#retryBuild() should return response") {
      val subscriber = client.retryBuild(userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#cancelBuild() should return response") {
      val subscriber = client.cancelBuild(userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#addSSHUser() should return response") {
      val subscriber = client.addSSHUser(userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#triggerNewBuild() should return response") {
      val request = TriggerNewBuildRequest()
      val subscriber = client.triggerNewBuild(userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#triggerNewBuildWithBranch() should return response") {
      val request = TriggerNewBuildWithBranchRequest()
      val subscriber = client.triggerNewBuildWithBranch(userName, project, branch, request).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#deleteCache() should return response") {
      val subscriber = client.deleteCache(userName, project).test()
      assertTrue(subscriber.isFinished())
    }

    test("#addSshKey() should complete") {
      val request = AddSshKeyRequest("hostname", "private_key")
      client.addSshKey(userName, project, request).test().assertResult()
    }

    test("#getCheckoutKeys() should return response") {
      val subscriber = client.getCheckoutKeys(userName, project).test()
      assertTrue(subscriber.isFinished())

      val checkoutKeys = subscriber.values().first()
      assertTrue(checkoutKeys.isNotEmpty())
      expectNotNull(checkoutKeys.first())
    }

    test("#createCheckoutKey() should return response") {
      val request = CreateCheckoutKeyRequest("deploy-key", true)
      val subscriber = client.createCheckoutKey(userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val checkoutKey = subscriber.values().first()
      expectNotNull(checkoutKey)
    }

    test("#getCheckoutKey() should return response") {
      val subscriber = client.getCheckoutKey(userName, project, "fingerprint").test()
      assertTrue(subscriber.isFinished())

      val checkoutKey = subscriber.values().first()
      expectNotNull(checkoutKey)
    }

    test("#deleteCheckoutKey() should return response") {
      val subscriber = client.deleteCheckoutKey(userName, project, "fingerprint").test()
      assertTrue(subscriber.isFinished())
    }

    test("#addUserSshKey() should return response") {
      val request = AddSshKeyRequest("hostname", "private_key")
      val subscriber = client.addUserSshKey(request).test()
      assertTrue(subscriber.isFinished())
    }

    test("#addHerokuKey() should return response") {
      val subscriber = client.addHerokuKey("apikey").test()
      assertTrue(subscriber.isFinished())
    }

    test("#getTestMetadata() should return response") {
      val subscriber = client.getTestMetadata(userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val response = subscriber.values().first()
      assertTrue(response.tests.isNotEmpty())
      expectNotNull(response.tests.first())
    }

    test("#getEnvironmentVariables() should return response") {
      val subscriber = client.getEnvironmentVariables(userName, project).test()
      assertTrue(subscriber.isFinished())

      val envVars = subscriber.values().first()
      assertTrue(envVars.isNotEmpty())
      expectNotNull(envVars.first())
    }

    test("#getEnvironmentVariable() should return response") {
      val subscriber = client.getEnvironmentVariable(userName, project, "MY_VAR").test()
      assertTrue(subscriber.isFinished())

      val envVar = subscriber.values().first()
      expectNotNull(envVar)
    }

    test("#getLatestArtifacts() should return response") {
      val subscriber = client.getLatestArtifacts(userName, project).test()
      assertTrue(subscriber.isFinished())

      val artifacts = subscriber.values().first()
      assertTrue(artifacts.isNotEmpty())
      expectNotNull(artifacts.first())
    }

    test("#triggerPipeline() should return response") {
      val request = TriggerPipelineRequest(branch = "main")
      val subscriber = client.triggerPipeline(userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val response = subscriber.values().first()
      expectNotNull(response)
    }

    test("#addEnvironmentVariable() should return response") {
      val request = AddEnvironmentVariableRequest("MY_VAR", "my_value")
      val subscriber = client.addEnvironmentVariable(userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val envVar = subscriber.values().first()
      expectNotNull(envVar)
    }

    test("#deleteSshKey() should complete") {
      val request = DeleteSshKeyRequest("fingerprint", "hostname")
      client.deleteSshKey(userName, project, request).test().assertResult()
    }

    test("#deleteEnvironmentVariable() should return response") {
      val subscriber = client.deleteEnvironmentVariable(userName, project, "MY_VAR").test()
      assertTrue(subscriber.isFinished())
    }
  }

  group("CircleCIAPIClientV1_1") {
    beforeEachTest {
      client1_1 = MockCircleCIAPIClientV1_1()
      RxJavaPlugins.onComputationScheduler(TestScheduler())
      RxJavaPlugins.onIoScheduler(TestScheduler())
      RxJavaPlugins.onNewThreadScheduler(TestScheduler())
    }

    test("#getMe() should return response") {
      val subscriber = client1_1.getMe().test()
      assertTrue(subscriber.isFinished())

      val user = subscriber.values().first()
      expectNotNull(user)
    }

    test("#getProjects() should return response") {
      val subscriber = client1_1.getProjects().test()
      assertTrue(subscriber.isFinished())

      val projects = subscriber.values().first()
      assertTrue(projects.isNotEmpty())

      val project = projects.first()
      expectNotNull(project)
    }

    test("#getProjectBuilds() should return response") {
      val subscriber = client1_1.getProjectBuilds(vcsType, userName, project).test()
      assertTrue(subscriber.isFinished())

      val builds = subscriber.values().first()
      assertTrue(builds.isNotEmpty())

      val build = builds.first()
      expectNotNull(build)
    }

    test("#getBranchBuilds() should return response") {
      val subscriber = client1_1.getBranchBuilds(vcsType, userName, project, branch).test()
      assertTrue(subscriber.isFinished())

      val builds = subscriber.values().first()
      assertTrue(builds.isNotEmpty())

      val build = builds.first()
      expectNotNull(build)
    }

    test("#getRecentBuilds() should return response") {
      val subscriber = client1_1.getRecentBuilds().test()
      assertTrue(subscriber.isFinished())

      val builds = subscriber.values().first()
      assertTrue(builds.isNotEmpty())

      val build = builds.first()
      expectNotNull(build)
    }

    test("#getBuild() should return response") {
      val subscriber = client1_1.getBuild(vcsType, userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)

      val commit = build.allCommitDetails!!.first()
      expectNotNull(commit)

      val step = build.steps!!.first()
      expectNotNull(step)

      val action = step.actions.first()
      expectNotNull(action)
    }

    test("#retryBuild() should return response") {
      val subscriber = client1_1.retryBuild(vcsType, userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#cancelBuild() should return response") {
      val subscriber = client1_1.cancelBuild(vcsType, userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#addSSHUser() should return response") {
      val subscriber = client1_1.addSSHUser(vcsType, userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#triggerNewBuild() should return response") {
      val request = TriggerNewBuildRequest()
      val subscriber = client1_1.triggerNewBuild(vcsType, userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#triggerNewBuildWithBranch() should return response") {
      val request = TriggerNewBuildWithBranchRequest()
      val subscriber = client1_1.triggerNewBuildWithBranch(vcsType, userName, project, branch, request).test()
      assertTrue(subscriber.isFinished())

      val build = subscriber.values().first()
      expectNotNull(build)
    }

    test("#deleteCache() should return response") {
      val subscriber = client1_1.deleteCache(vcsType, userName, project).test()
      assertTrue(subscriber.isFinished())
    }

    test("#addUserSshKey() should return response") {
      val request = AddSshKeyRequest("hostname", "private_key")
      val subscriber = client1_1.addUserSshKey(request).test()
      assertTrue(subscriber.isFinished())
    }

    test("#addHerokuKey() should return response") {
      val subscriber = client1_1.addHerokuKey("apikey").test()
      assertTrue(subscriber.isFinished())
    }

    test("#followProject() should return response") {
      val subscriber = client1_1.followProject(vcsType, userName, project).test()
      assertTrue(subscriber.isFinished())
    }

    test("#addSshKey() should complete") {
      val request = AddSshKeyRequest("hostname", "private_key")
      client1_1.addSshKey(vcsType, userName, project, request).test().assertResult()
    }

    test("#getCheckoutKeys() should return response") {
      val subscriber = client1_1.getCheckoutKeys(vcsType, userName, project).test()
      assertTrue(subscriber.isFinished())

      val checkoutKeys = subscriber.values().first()
      assertTrue(checkoutKeys.isNotEmpty())
      expectNotNull(checkoutKeys.first())
    }

    test("#createCheckoutKey() should return response") {
      val request = CreateCheckoutKeyRequest("deploy-key", true)
      val subscriber = client1_1.createCheckoutKey(vcsType, userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val checkoutKey = subscriber.values().first()
      expectNotNull(checkoutKey)
    }

    test("#getCheckoutKey() should return response") {
      val subscriber = client1_1.getCheckoutKey(vcsType, userName, project, "fingerprint").test()
      assertTrue(subscriber.isFinished())

      val checkoutKey = subscriber.values().first()
      expectNotNull(checkoutKey)
    }

    test("#deleteCheckoutKey() should return response") {
      val subscriber = client1_1.deleteCheckoutKey(vcsType, userName, project, "fingerprint").test()
      assertTrue(subscriber.isFinished())
    }

    test("#getTestMetadata() should return response") {
      val subscriber = client1_1.getTestMetadata(vcsType, userName, project, buildNum).test()
      assertTrue(subscriber.isFinished())

      val response = subscriber.values().first()
      assertTrue(response.tests.isNotEmpty())
      expectNotNull(response.tests.first())
    }

    test("#getEnvironmentVariables() should return response") {
      val subscriber = client1_1.getEnvironmentVariables(vcsType, userName, project).test()
      assertTrue(subscriber.isFinished())

      val envVars = subscriber.values().first()
      assertTrue(envVars.isNotEmpty())
      expectNotNull(envVars.first())
    }

    test("#getEnvironmentVariable() should return response") {
      val subscriber = client1_1.getEnvironmentVariable(vcsType, userName, project, "MY_VAR").test()
      assertTrue(subscriber.isFinished())

      val envVar = subscriber.values().first()
      expectNotNull(envVar)
    }

    test("#getLatestArtifacts() should return response") {
      val subscriber = client1_1.getLatestArtifacts(vcsType, userName, project).test()
      assertTrue(subscriber.isFinished())

      val artifacts = subscriber.values().first()
      assertTrue(artifacts.isNotEmpty())
      expectNotNull(artifacts.first())
    }

    test("#triggerPipeline() should return response") {
      val request = TriggerPipelineRequest(branch = "main")
      val subscriber = client1_1.triggerPipeline(vcsType, userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val response = subscriber.values().first()
      expectNotNull(response)
    }

    test("#addEnvironmentVariable() should return response") {
      val request = AddEnvironmentVariableRequest("MY_VAR", "my_value")
      val subscriber = client1_1.addEnvironmentVariable(vcsType, userName, project, request).test()
      assertTrue(subscriber.isFinished())

      val envVar = subscriber.values().first()
      expectNotNull(envVar)
    }

    test("#deleteSshKey() should complete") {
      val request = DeleteSshKeyRequest("fingerprint", "hostname")
      client1_1.deleteSshKey(vcsType, userName, project, request).test().assertResult()
    }

    test("#deleteEnvironmentVariable() should return response") {
      val subscriber = client1_1.deleteEnvironmentVariable(vcsType, userName, project, "MY_VAR").test()
      assertTrue(subscriber.isFinished())
    }
  }
})

private fun <T : Any> TestObserver<T>.isFinished(): Boolean {
  assertNoErrors()
  assertComplete()
  return true
}

private fun expectNotNull(user: User) {
  assertNotNull(user.avatarUrl)
  assertNotNull(user.login)
  assertNotNull(user.name)
  assertNotNull(user.projects)
  assertNotNull(user.selectedEmail)
  assertNotNull(user.pusherId)
}

private fun expectNotNull(project: Project) {
  assertNotNull(project.branches)
  assertNotNull(project.parallel)
  assertNotNull(project.reponame)
  assertNotNull(project.username)
  assertNotNull(project.vcsUrl)
}

private fun expectNotNull(build: Build) {
  assertNotNull(build.authorEmail)
  assertNotNull(build.authorDate)
  assertNotNull(build.authorName)
  assertNotNull(build.body)
  assertNotNull(build.branch)
  assertNotNull(build.buildNum)
  assertNotNull(build.buildTimeMillis)
  assertNotNull(build.buildUrl)
  assertNotNull(build.canceled)
  assertNull(build.canceler)
  assertNotNull(build.committerEmail)
  assertNotNull(build.committerDate)
  assertNotNull(build.committerName)
  assertNull(build.compare)
  assertNull(build.dontBuild)
  assertNull(build.failed)
  assertNotNull(build.infrastructureFail)
  assertNotNull(build.isFirstGreenBuild)
  assertNull(build.jobName)
  assertNotNull(build.lifecycle)
  assertNotNull(build.outcome)
  assertNotNull(build.queuedAt)
  assertNull(build.retryOf)
  assertNotNull(build.reponame)
  assertNotNull(build.startTime)
  assertNotNull(build.status)
  assertNotNull(build.stopTime)
  assertNotNull(build.subject)
  assertNotNull(build.timedout)
  assertNotNull(build.usageQueuedAt)
  assertNotNull(build.username)
  assertNotNull(build.vcsRevision)
  assertNull(build.vcsTag)
  assertNotNull(build.vcsUrl)
  assertNotNull(build.why)
}

private fun expectNotNull(step: BuildStep) {
  assertNotNull(step.name)
  assertNotNull(step.actions)
}

private fun expectNotNull(action: BuildAction) {
  assertNull(action.bashCommand)
  assertNull(action.canceled)
  assertNotNull(action.endTime)
  assertNull(action.exitCode)
  assertNull(action.failed)
  assertNotNull(action.hasOutput)
  assertNull(action.infrastructureFail)
  assertNotNull(action.index)
  assertNotNull(action.name)
  assertNotNull(action.outputUrl)
  assertNotNull(action.parallel)
  assertNotNull(action.runTimeMillis)
  assertNotNull(action.startTime)
  assertNotNull(action.status)
  assertNotNull(action.step)
  assertNull(action.timedout)
  assertNotNull(action.truncated)
  assertNotNull(action.type)
}

private fun expectNotNull(commit: Commit) {
  assertNotNull(commit.authorDate)
  assertNotNull(commit.authorEmail)
  assertNotNull(commit.authorLogin)
  assertNotNull(commit.authorName)
  assertNotNull(commit.body)
  assertNotNull(commit.branch)
  assertNotNull(commit.commit)
  assertNotNull(commit.commitUrl)
  assertNotNull(commit.committerDate)
  assertNotNull(commit.committerEmail)
  assertNotNull(commit.committerLogin)
  assertNotNull(commit.committerName)
  assertNotNull(commit.subject)
}

private fun expectNotNull(artifact: Artifact) {
  assertNotNull(artifact.nodeIndex)
  assertNotNull(artifact.path)
  assertNotNull(artifact.prettyPath)
  assertNotNull(artifact.url)
}

private fun expectNotNull(checkoutKey: CheckoutKey) {
  assertNotNull(checkoutKey.type)
  assertNotNull(checkoutKey.preferred)
  assertNotNull(checkoutKey.created_at)
  assertNotNull(checkoutKey.fingerprint)
  assertNotNull(checkoutKey.public_key)
}

private fun expectNotNull(testMetadata: TestMetadata) {
  assertNotNull(testMetadata.file)
  assertNotNull(testMetadata.source)
  assertNotNull(testMetadata.result)
  assertNotNull(testMetadata.name)
  assertNotNull(testMetadata.classname)
}

private fun expectNotNull(envVar: EnvironmentVariable) {
  assertNotNull(envVar.name)
  assertNotNull(envVar.value)
}

private fun expectNotNull(response: TriggerPipelineResponse) {
  assertNotNull(response.status)
  assertNotNull(response.body)
}
