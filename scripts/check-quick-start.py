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
        (project / "settings.gradle").write_text(SETTINGS)
        plugin = 'plugins { id("org.jetbrains.kotlin.jvm") }'
        (project / build_file).write_text(f"{plugin}\n\n{build_script}")
        sources = project / "src/main/kotlin"
        sources.mkdir(parents=True)
        (sources / "Main.kt").write_text(source)
        subprocess.run(
            [ROOT / "gradlew", "--console=plain", *gradle_options, "compileKotlin"],
            cwd=project,
            check=True,
        )


def compile_artifact_downloads(readme: str) -> None:
    heading = "#### Awaiting Single results"
    version = "0.0.0-docs-test"
    dependencies = code_block(readme, heading, "groovy").replace("master-SNAPSHOT", version)
    build_script = (
        "kotlin { jvmToolchain(21) }\nrepositories { mavenLocal(); mavenCentral() }\n"
        + dependencies
    )
    PROJECT_CACHE.mkdir(exist_ok=True)
    with TemporaryDirectory(prefix="maven-", dir=PROJECT_CACHE) as repository:
        repo_option = f"-Dmaven.repo.local={repository}"
        subprocess.run(
            [ROOT / "gradlew", "--console=plain", repo_option, "publishToMavenLocal"],
            cwd=ROOT,
            env={**os.environ, "JITPACK": "true", "VERSION": version},
            check=True,
        )
        compile_example(
            "README suspend artifact downloads",
            "build.gradle",
            build_script,
            code_block(readme, heading, "kotlin"),
            (repo_option,),
        )


def main(argv: Sequence[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--artifact-downloads",
        action="store_true",
        help="Compile the suspend artifact examples against a local publication.",
    )
    args = parser.parse_args(argv)
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    if args.artifact_downloads:
        compile_artifact_downloads(readme)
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
