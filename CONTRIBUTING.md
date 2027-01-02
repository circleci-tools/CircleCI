# Contributing

## Set up the project

Install JDK 21, the version used by CI, and point `JAVA_HOME` to it. Fork the
repository on GitHub, clone your fork, and create a branch from `master`. Use
the Gradle wrapper included in the repository.

## Run the checks

From the repository root, run the same Gradle tasks as CI:

```sh
./gradlew build
./gradlew jacocoTestReport
```

The build treats Kotlin compiler warnings as errors in both production and test code.
Spotless checks trailing whitespace and final newlines in Kotlin sources and
root Gradle scripts. The ktlint CLI checks
consecutive blank lines, unused imports, and unnecessary semicolons using
`.editorconfig`. It requires parentheses when mixing `&&` and `||`.
If one branch of an `if` expression uses braces, all branches must use them.
Loop bodies on a separate line must also use braces.
Run `./gradlew spotlessCheck` for both checks or `./gradlew spotlessApply` to
apply automatic fixes. Add parentheses manually to clarify the intended grouping.

On Windows, use `gradlew.bat` in place of `./gradlew`.

CI runs `python3 scripts/check-quick-start.py` on pull requests and pushes to
`master`. Run it locally to compile the README quick start and all five Getting
Started steps with version 2.1.2 in fresh Gradle projects. The check uses both
documented Gradle DSLs for Getting Started, resolves dependencies from Maven
Central and JitPack, and needs no API token.

CI also compiles the README's suspend artifact downloads in a standalone Kotlin
project against the Maven publication verified earlier in the job. Run
`python3 scripts/check-quick-start.py --artifact-downloads` to reproduce this
check locally with a temporary Maven publication and without an API token.

The Spek tests live in `src/test/kotlin`. When changing an API method, look for
the corresponding client spec and mock client there. Gradle applies `--tests`
filters to Spek scopes. Select a spec by class name to run all its cases:

```sh
./gradlew test --tests 'com.github.unhappychoice.circleci.SshKeySpec'
```

See the [architecture guide](docs/architecture.md) for the client structure and
where to start when changing an endpoint.

## Open a pull request

Push your branch to your fork and open a pull request against
`circleci-tools/CircleCI:master`. Describe what changed, why, and which checks
you ran. See the [Code of Conduct](CODE_OF_CONDUCT.md) for community guidelines.

## Build the documentation site

With Python 3.12, install MkDocs NG in a virtual environment and build the site
from the repository root.

```sh
python -m pip install -r requirements.txt
python -m mkdocs build --strict
```

To refresh `requirements-lock.txt`, use a clean Python 3.12 virtual
environment with the pip version pinned in the Documentation workflow. Install
the `mkdocs-ng` version from `requirements.txt` directly, then run
`python -m pip freeze --exclude mkdocs-ng > requirements-lock.txt`.

The workflow builds the site for pull requests against `master` and deploys
from `master`. For the first deployment, select **GitHub Actions** as the
source under **Settings → Pages**, then run the **Documentation** workflow
on `master`.

## Check Python scripts

Use the Python 3.12 virtual environment to run the script checks from the
Documentation workflow:

```sh
python -m pip install -r requirements-lint.txt
python -m ruff check scripts
python -m ruff format --check scripts
python -m mypy
python -X warn_default_encoding -W error::EncodingWarning -m unittest discover -s scripts
```

Run `python -m ruff format scripts` to apply formatting fixes.
