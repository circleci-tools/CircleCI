# Getting Started

This walks through adding the library to a Gradle project and calling a few
V2 endpoints end to end. See the [README](https://github.com/circleci-tools/CircleCI/blob/master/README.md) for the shortest
possible quick start.

## Install

Use JDK 21 in your Kotlin/JVM Gradle project. Resolve CircleCI from JitPack
and RxJava 2 from Maven Central. Declare RxJava 2 explicitly because version
`2.1.2` exposes its types without declaring it as a compile dependency.
A build from `master` uses RxJava 3 and also provides the asynchronous and
CircleCI Server factories and the API v3 client.

Groovy DSL (`build.gradle`):

```groovy
kotlin {
    jvmToolchain(21)
}
repositories {
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
}
dependencies {
    implementation 'com.github.circleci-tools:circleci:2.1.2'
    implementation 'io.reactivex.rxjava2:rxjava:2.2.21'
}
```

Kotlin DSL (`build.gradle.kts`):

```kotlin
kotlin {
    jvmToolchain(21)
}
repositories {
    mavenCentral()
    maven("https://jitpack.io")
}
dependencies {
    implementation("com.github.circleci-tools:circleci:2.1.2")
    implementation("io.reactivex.rxjava2:rxjava:2.2.21")
}
```

## A first walkthrough

This CircleCI Cloud walkthrough supports **GitHub OAuth** and **Bitbucket Cloud
(OAuth)** pipelines. Step 4 uses `triggerNewPipeline`, whose [CircleCI API v2
endpoint](https://circleci.com/docs/api/v2/#operation/triggerPipeline) excludes
GitHub App and GitLab pipelines.

- **GitHub App:** Follow CircleCI's [guide to triggering a pipeline using the API](https://circleci.com/docs/guides/orchestrate/triggers-overview/#run-a-pipeline-using-the-api).
- **GitLab:** Follow CircleCI's [trigger setup guide](https://circleci.com/docs/guides/orchestrate/set-up-triggers/) and select the GitLab tab to configure a trigger for repository events.

Set `CIRCLECI_TOKEN` to a CircleCI Cloud personal API token before running
any of the snippets below.

### 1. Confirm the token works

```kotlin
import com.github.unhappychoice.circleci.CircleCIAPIClient
import com.github.unhappychoice.circleci.v2.request.TriggerNewPipelineRequest

fun main() {
    val token = requireNotNull(System.getenv("CIRCLECI_TOKEN"))
    val api = CircleCIAPIClient(token)
    val me = api.clientV2().getMe().blockingFirst()
    println("Authenticated as ${me.login}")
}
```

Paste the snippets from steps 2 through 5 in order inside `main()`, immediately
before its closing brace. Keep the imports at the top of the file.

### 2. Look up a project

In the CircleCI web app, open **Projects**, select the ellipsis menu next to your
project, and go to **Project Settings → Overview**. Copy the **Project Slug**
shown there and use it in each of the next three snippets. GitHub OAuth and
Bitbucket Cloud slugs use a provider, organization name, and repository name
(for example, `gh/my-org/my-project`). GitHub App and GitLab slugs use
`circleci/<organization-id>/<project-id>`.

```kotlin
val project = api.clientV2().getProjectBySlug("gh/my-org/my-project").blockingFirst()
println("${project.name} (${project.organizationName})")
```

### 3. List its recent pipelines

```kotlin
val pipelines = api.clientV2().getProjectPipelines("gh/my-org/my-project").blockingFirst()
pipelines.items.forEach { pipeline ->
    println("#${pipeline.number} ${pipeline.state} on ${pipeline.vcs?.branch}")
}
```

### 4. Trigger a new pipeline

```kotlin
val triggered = api.clientV2()
    .triggerNewPipeline("gh/my-org/my-project", TriggerNewPipelineRequest(branch = "main"))
    .blockingFirst()
println("Triggered pipeline #${triggered.number}, state ${triggered.state}")
```

### 5. Inspect its workflows

```kotlin
val workflows = api.clientV2().getPipelineWorkflows(triggered.id).blockingFirst()
workflows.items.forEach { workflow ->
    println("${workflow.name}: ${workflow.status}")
}
```

## Where to go next

- [Usage and API Reference](usage.md) indexes every client method by resource.
- [Architecture](architecture.md) explains how a request flows through the library and where to look when changing an endpoint.
- [Troubleshooting](troubleshooting.md) covers token and CircleCI Server URL errors.
- The README's "CircleCI Cloud API v3" and "Download a V2 job artifact" sections cover triggering and polling API v3 runs and streaming job artifacts, both available on `master`.
