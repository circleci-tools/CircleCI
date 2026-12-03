"""Compile the documented 2.1.2 quick starts with JDK 21 and the Gradle wrapper."""

import re
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory


ROOT = Path(__file__).resolve().parents[1]
PROJECT_CACHE = ROOT / ".gradle"
KOTLIN_VERSION = "2.4.21"


def code_block(document, heading, language):
    _, _, section = document.partition(heading + "\n")
    match = re.search(rf"^```{language}\n(.*?)^```$", section, re.M | re.S)
    if match is None:
        raise ValueError(f"Missing {language} code block after {heading}")
    return match.group(1)


def compile_example(name, build_file, build_script, source):
    print(f"Compiling {name}", flush=True)
    PROJECT_CACHE.mkdir(exist_ok=True)
    with TemporaryDirectory(prefix="quick-start-", dir=PROJECT_CACHE) as directory:
        project = Path(directory)
        (project / "settings.gradle").write_text("rootProject.name = 'quick-start'\n")
        plugin = f'plugins {{ id("org.jetbrains.kotlin.jvm") version "{KOTLIN_VERSION}" }}'
        (project / build_file).write_text(f"{plugin}\n\n{build_script}")
        sources = project / "src/main/kotlin"
        sources.mkdir(parents=True)
        (sources / "Main.kt").write_text(source)
        subprocess.run([ROOT / "gradlew", "--console=plain", "compileKotlin"], cwd=project, check=True)


if __name__ == "__main__":
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    guide = (ROOT / "docs/getting-started.md").read_text(encoding="utf-8")
    compile_example(
        "README",
        "build.gradle",
        code_block(readme, "## Installation", "groovy"),
        code_block(readme, "## Quick start", "kotlin"),
    )
    guide_source = code_block(guide, "### 1. Confirm the token works", "kotlin")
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
