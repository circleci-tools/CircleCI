import runpy
import unittest
from pathlib import Path
from shutil import copyfile
from tempfile import TemporaryDirectory
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]


class QuickStartTest(unittest.TestCase):
    def test_existing_publication_is_used_without_republishing(self) -> None:
        main = runpy.run_path(str(ROOT / "scripts/check-quick-start.py"))["main"]
        with (
            TemporaryDirectory() as directory,
            patch.dict(main.__globals__, {"PROJECT_CACHE": Path(directory)}),
            patch("subprocess.run") as gradle,
        ):
            repository = Path(directory).resolve() / "verified maven"

            def inspect_compile(command: list[Path | str], *, cwd: Path, check: bool) -> None:
                self.assertEqual(
                    command[-2:], [f"-Dmaven.repo.local={repository}", "compileKotlin"]
                )
                build = (cwd / "build.gradle").read_text(encoding="utf-8")
                self.assertIn("com.github.circleci-tools:circleci:1.2.3-ci", build)
                self.assertIn("ignoreGradleMetadataRedirection()", build)
                source = (cwd / "src/main/kotlin/Main.kt").read_text(encoding="utf-8")
                self.assertEqual(source.count("suspend fun "), 1)
                self.assertIn("suspend fun downloadArtifact(client: CircleCIArtifactClient", source)
                self.assertTrue(check)

            gradle.side_effect = inspect_compile
            main(
                (
                    "--artifact-downloads",
                    "--maven-repo",
                    str(repository),
                    "--maven-version",
                    "1.2.3-ci",
                )
            )
            self.assertEqual(gradle.call_count, 1)

    def test_standalone_publishes_then_compiles_with_the_same_repository(self) -> None:
        main = runpy.run_path(str(ROOT / "scripts/check-quick-start.py"))["main"]
        with (
            TemporaryDirectory() as directory,
            patch.dict(main.__globals__, {"PROJECT_CACHE": Path(directory)}),
            patch("subprocess.run") as gradle,
        ):
            main(("--artifact-downloads",))
            publish, compile_downloads = gradle.call_args_list
            self.assertEqual(publish.args[0][-1], "publishToMavenLocal")
            self.assertEqual(compile_downloads.args[0][-1], "compileKotlin")
            self.assertEqual(publish.args[0][-2], compile_downloads.args[0][-2])
            self.assertEqual(publish.kwargs["env"]["VERSION"], "0.0.0-docs-test")
            self.assertEqual(publish.kwargs["env"]["JITPACK"], "true")

    def test_existing_publication_requires_both_options_and_artifact_mode(self) -> None:
        main = runpy.run_path(str(ROOT / "scripts/check-quick-start.py"))["main"]
        for args in (
            ("--artifact-downloads", "--maven-repo", "repo"),
            ("--artifact-downloads", "--maven-version", "1.2.3"),
            ("--maven-repo", "repo", "--maven-version", "1.2.3"),
        ):
            with self.subTest(args=args):
                with patch("sys.stderr"), self.assertRaises(SystemExit) as error:
                    main(args)
                self.assertEqual(error.exception.code, 2)

    def test_all_examples_use_the_shared_kotlin_version(self) -> None:
        properties = "kotlin_version=9.8.7-test\n"
        build_files: list[str] = []

        def inspect_build(command: list[Path | str], *, cwd: Path, check: bool) -> None:
            self.assertEqual(command[-1], "compileKotlin")
            self.assertTrue(check)
            self.assertEqual((cwd / "gradle.properties").read_text(encoding="utf-8"), properties)
            self.assertIn(
                "providers.gradleProperty('kotlin_version').get()",
                (cwd / "settings.gradle").read_text(encoding="utf-8"),
            )
            (build_file,) = cwd.glob("build.gradle*")
            plugin, dependencies = build_file.read_text(encoding="utf-8").split("\n\n", 1)
            self.assertEqual(plugin, 'plugins { id("org.jetbrains.kotlin.jvm") }')
            self.assertIn("com.github.circleci-tools:circleci:2.1.2", dependencies)
            build_files.append(build_file.name)

        with TemporaryDirectory() as directory:
            project = Path(directory)
            for name in ("scripts/check-quick-start.py", "README.md", "docs/getting-started.md"):
                destination = project / name
                destination.parent.mkdir(parents=True, exist_ok=True)
                copyfile(ROOT / name, destination)
            (project / "gradle.properties").write_text(properties, encoding="utf-8")
            script = project / "scripts/check-quick-start.py"
            with (
                patch("sys.argv", [str(script)]),
                patch("subprocess.run", side_effect=inspect_build),
            ):
                runpy.run_path(str(script), run_name="__main__")

        self.assertEqual(build_files, ["build.gradle", "build.gradle", "build.gradle.kts"])
