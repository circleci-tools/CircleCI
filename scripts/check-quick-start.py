"""Compile the documented 2.1.2 quick starts with JDK 21 and the Gradle wrapper."""

import re
import subprocess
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


def code_block(document, heading, language):
    _, _, section = document.partition(heading + "\n")
    section = re.split(r"^#{1,6} ", section, maxsplit=1, flags=re.M)[0]
    match = re.search(rf"^```{language}\n(.*?)^```$", section, re.M | re.S)
    if match is None:
        raise ValueError(f"Missing {language} code block after {heading}")
    return match.group(1)


def walkthrough_source(guide):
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


def compile_example(name, build_file, build_script, source):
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
            [ROOT / "gradlew", "--console=plain", "compileKotlin"], cwd=project, check=True
        )


if __name__ == "__main__":
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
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
