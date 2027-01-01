"""Compile documented Kotlin examples with JDK 21 and the Gradle wrapper."""

import argparse
import os
import re
import subprocess
from collections.abc import Sequence
from pathlib import Path
from shutil import copyfile
from tempfile import TemporaryDirectory
from textwrap import indent


ROOT = Path(__file__).resolve().parents[1]
PROJECT_CACHE = ROOT / ".gradle"
SETTINGS = """\
pluginManagement {
    plugins {
        id 'org.jetbrains.kotlin.jvm' version providers.gradleProperty('kotlin_version').get()
    }
}

rootProject.name = 'quick-start'
"""


class Arguments(argparse.Namespace):
    artifact_downloads: bool
    maven_repo: Path | None
    maven_version: str | None


def code_block(document: str, heading: str, language: str) -> str:
    _, _, section = document.partition(heading + "\n")
    section = re.split(r"^#{1,6} ", section, maxsplit=1, flags=re.M)[0]
    match = re.search(rf"^```{language}\n(.*?)^```$", section, re.M | re.S)
    if match is None:
        raise ValueError(f"Missing {language} code block after {heading}")
    return match.group(1)


def walkthrough_source(guide: str) -> str:
    headings = (
        "### 1. Confirm the token works",
        "### 2. Look up a project",
        "### 3. List its recent pipelines",
        "### 4. Trigger a new pipeline",
        "### 5. Inspect its workflows",
    )
    first, *remaining = (code_block(guide, heading, "kotlin") for heading in headings)
    before, close = first.rsplit("}", 1)
    return before + "\n" + indent("\n".join(remaining), "    ") + "}" + close


def compile_example(
    name: str,
    build_file: str,
    build_script: str,
    source: str,
    gradle_options: tuple[str, ...] = (),
) -> None:
    print(f"Compiling {name}", flush=True)
    PROJECT_CACHE.mkdir(exist_ok=True)
    with TemporaryDirectory(prefix="quick-start-", dir=PROJECT_CACHE) as directory:
        project = Path(directory)
        copyfile(ROOT / "gradle.properties", project / "gradle.properties")
        (project / "settings.gradle").write_text(SETTINGS, encoding="utf-8")
        plugin = 'plugins { id("org.jetbrains.kotlin.jvm") }'
        (project / build_file).write_text(f"{plugin}\n\n{build_script}", encoding="utf-8")
        sources = project / "src/main/kotlin"
        sources.mkdir(parents=True)
        (sources / "Main.kt").write_text(source, encoding="utf-8")
        subprocess.run(
            [ROOT / "gradlew", "--console=plain", *gradle_options, "compileKotlin"],
            cwd=project,
            check=True,
        )


def compile_artifact_downloads(readme: str, repository: Path, version: str) -> None:
    heading = "#### Awaiting Single results"
    dependencies = code_block(readme, heading, "groovy").replace("master-SNAPSHOT", version)
    build_script = (
        """\
kotlin { jvmToolchain(21) }
repositories {
    exclusiveContent {
        forRepository {
            mavenLocal {
                metadataSources {
                    mavenPom()
                    ignoreGradleMetadataRedirection()
                }
            }
        }
        filter { includeModule('com.github.circleci-tools', 'circleci') }
    }
    mavenCentral()
}
"""
        + dependencies
    )
    compile_example(
        "README suspend artifact downloads",
        "build.gradle",
        build_script,
        code_block(readme, heading, "kotlin"),
        (f"-Dmaven.repo.local={repository.resolve()}",),
    )


def publish_and_compile_artifact_downloads(readme: str) -> None:
    version = "0.0.0-docs-test"
    PROJECT_CACHE.mkdir(exist_ok=True)
    with TemporaryDirectory(prefix="maven-", dir=PROJECT_CACHE) as directory:
        repository = Path(directory)
        subprocess.run(
            [
                ROOT / "gradlew",
                "--console=plain",
                f"-Dmaven.repo.local={repository}",
                "publishToMavenLocal",
            ],
            cwd=ROOT,
            env={**os.environ, "JITPACK": "true", "VERSION": version},
            check=True,
        )
        compile_artifact_downloads(readme, repository, version)


def main(argv: Sequence[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--artifact-downloads",
        action="store_true",
        help="Compile the suspend artifact examples against a local publication.",
    )
    parser.add_argument("--maven-repo", type=Path, help="Path to an existing Maven repository.")
    parser.add_argument("--maven-version", help="Version of the existing CircleCI publication.")
    args = parser.parse_args(argv, namespace=Arguments())
    repository, version = args.maven_repo, args.maven_version
    if repository is not None or version is not None:
        if not args.artifact_downloads or repository is None or not version:
            parser.error(
                "--maven-repo and --maven-version must be used together with --artifact-downloads"
            )

    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    if repository is not None and version:
        compile_artifact_downloads(readme, repository, version)
        return
    if args.artifact_downloads:
        publish_and_compile_artifact_downloads(readme)
        return

    guide = (ROOT / "docs/getting-started.md").read_text(encoding="utf-8")
    compile_example(
        "README",
        "build.gradle",
        code_block(readme, "### JitPack", "groovy"),
        code_block(readme, "## Quick start", "kotlin"),
    )
    guide_source = walkthrough_source(guide)
    compile_example(
        "Getting Started (Groovy DSL)",
        "build.gradle",
        code_block(guide, "Groovy DSL (`build.gradle`):", "groovy"),
        guide_source,
    )
    compile_example(
        "Getting Started (Kotlin DSL)",
        "build.gradle.kts",
        code_block(guide, "Kotlin DSL (`build.gradle.kts`):", "kotlin"),
        guide_source,
    )


if __name__ == "__main__":
    main()
