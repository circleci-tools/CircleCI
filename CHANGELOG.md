# Changelog

All notable changes to this project are documented in this file. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and version numbers match the
tags on [GitHub Releases](https://github.com/circleci-tools/CircleCI/releases).

Versions published before `2.0.0` predate this changelog; see the
[tags](https://github.com/circleci-tools/CircleCI/tags) for that history.

## [Unreleased]

Changes on `master` that have not shipped in a tagged release yet:

### Changed
- Observables now use RxJava 3 (`io.reactivex.rxjava3.core.Observable`) instead of RxJava 2.
- `CircleCIAPIClient.async(token)` and the CircleCI Cloud API v3 client (`clientV3()`) move
  to master ahead of the next release.
- V1 and V1.1 `deleteCache`, `deleteCheckoutKey`, and `deleteEnvironmentVariable`
  now return `Completable` instead of `Observable<Unit>`, allowing empty successful
  responses to complete. Replace `blockingSingle()` with `blockingAwait()`.
- V1 and V1.1 `addSshKey`, `addHerokuKey`, and `deleteSshKey` now return
  `Completable` instead of `Observable`. Replace `blockingSingle()` with
  `blockingAwait()` and item callbacks with completion callbacks. See the README
  migration guidance for [SSH keys](README.md#legacy-ssh-key-creation-and-deletion)
  and [Heroku keys](README.md#legacy-heroku-key-creation).
- V1.1 `followProject` now returns `Observable<FollowProjectResponse>` instead
  of `Observable<Unit>`. Update explicit return types and custom client overrides,
  and read `followed` and `firstBuild?.buildNum` from the response. See the
  [API reference example](docs/usage.md#follow-a-project-with-v11).

### Added
- `CircleCIAPIClient.server(token, instanceUrl)` and `.serverAsync(token, instanceUrl)` to
  connect a V2 client to an HTTPS CircleCI Server instance.
- `Observable<T>.await()` and `Completable.await()` suspend extension functions
  (`Coroutines.kt`), built on `kotlinx-coroutines-rx3`, alongside the existing RxJava3 API.
- `isValidSignature` (`WebhookSignatureVerifier.kt`) to verify a CircleCI outbound webhook
  delivery's `circleci-signature` header against the webhook's signing secret.

### Fixed
- `client()` and `client1_1()` now validate the token's header characters, matching the
  validation already done by `clientV2()` and `clientV3()`.

## [2.1.2] - 2026-11-14

### Changed
- Updated build dependencies: Axion Release, Gradle Wrapper, Kotlin, and Commons Codec.

## [2.1.1] - 2026-09-12

### Changed
- Updated build dependencies: Kotlin, Gradle Wrapper, Commons Codec, JUnit Platform
  Launcher, and Axion Release.

## [2.1.0] - 2026-02-27

### Added
- `jobNumber` and `projectSlug` to the V2 `Job` response model.

## [2.0.0] - 2026-02-16

### Changed
- Replaced the CircleCI badge in the README with a GitHub Actions badge.
- Updated build dependencies: JUnit Platform Launcher and Kotlin.

[Unreleased]: https://github.com/circleci-tools/CircleCI/compare/2.1.2...master
[2.1.2]: https://github.com/circleci-tools/CircleCI/compare/2.1.1...2.1.2
[2.1.1]: https://github.com/circleci-tools/CircleCI/compare/2.1.0...2.1.1
[2.1.0]: https://github.com/circleci-tools/CircleCI/compare/2.0.0...2.1.0
[2.0.0]: https://github.com/circleci-tools/CircleCI/compare/1.0.0...2.0.0
