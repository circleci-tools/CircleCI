import runpy
import unittest
from pathlib import Path
from shutil import copyfile
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch


ROOT = Path(__file__).resolve().parents[1]


class QuickStartTest(unittest.TestCase):
    def test_main_accepts_explicit_artifact_download_arguments(self) -> None:
        script = runpy.run_path(str(ROOT / "scripts/check-quick-start.py"))
        main = script["main"]
        compile_artifact_downloads = Mock()
        with patch.dict(
            main.__globals__, {"compile_artifact_downloads": compile_artifact_downloads}
        ):
            main(("--artifact-downloads",))
        compile_artifact_downloads.assert_called_once_with(
            (ROOT / "README.md").read_text(encoding="utf-8")
        )

    def test_all_examples_use_the_shared_kotlin_version(self) -> None:
        properties = "kotlin_version=9.8.7-test\n"
        build_files: list[str] = []

        def inspect_build(command: list[Path | str], *, cwd: Path, check: bool) -> None:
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
            script = project / "scripts/check-quick-start.py"
            with (
                patch("sys.argv", [str(script)]),
                patch("subprocess.run", side_effect=inspect_build),
            ):
                runpy.run_path(str(script), run_name="__main__")

        self.assertEqual(build_files, ["build.gradle", "build.gradle", "build.gradle.kts"])
