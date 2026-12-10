import runpy
import sys
import unittest
from pathlib import Path
from shutil import copyfile
from tempfile import TemporaryDirectory
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]


class QuickStartTest(unittest.TestCase):
    def test_all_examples_use_the_shared_kotlin_version(self):
        properties = "kotlin_version=9.8.7-test\n"
        build_files = []

        def inspect_build(command, *, cwd, check):
            self.assertEqual(command[-1], "compileKotlin")
            self.assertTrue(check)
            self.assertEqual((cwd / "gradle.properties").read_text(), properties)
            self.assertIn(
                "providers.gradleProperty('kotlin_version').get()",
                (cwd / "settings.gradle").read_text(),
            )
            (build_file,) = cwd.glob("build.gradle*")
            plugin, dependencies = build_file.read_text().split("\n\n", 1)
            self.assertEqual(plugin, 'plugins { id("org.jetbrains.kotlin.jvm") }')
            self.assertIn("com.github.circleci-tools:circleci:2.1.2", dependencies)
            build_files.append(build_file.name)

        with TemporaryDirectory() as directory:
            project = Path(directory)
            for name in ("scripts/check-quick-start.py", "README.md", "docs/getting-started.md"):
                destination = project / name
                destination.parent.mkdir(parents=True, exist_ok=True)
                copyfile(ROOT / name, destination)
            (project / "gradle.properties").write_text(properties)
            with (
                patch("subprocess.run", side_effect=inspect_build),
                patch.object(sys, "argv", ["check-quick-start.py"]),
            ):
                runpy.run_path(str(project / "scripts/check-quick-start.py"), run_name="__main__")

        self.assertEqual(build_files, ["build.gradle", "build.gradle", "build.gradle.kts"])
