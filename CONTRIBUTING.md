# Contributing

Install JDK 21; toolchains are not downloaded automatically. Use the committed Gradle
wrapper rather than a system Gradle installation.

```shell
./gradlew spotlessApply
./gradlew clean spotlessCheck build
```

For a deliberately cache-free final verification, append `--no-build-cache`.

## Commit messages

PR titles and commits must use Conventional Commits: `type(scope): description`
(scope optional), for example `feat(webmvc): support sparse fieldsets`,
`fix: reject invalid queries`, or `chore: update tooling`. Mark breaking changes
with `!` before the colon or a `BREAKING CHANGE:` footer. CI checks both the title
and commit range so squash and rebase merges remain supported. See
[ADR 0006](docs/adr/0006-independent-spring-release-lifecycle.md) for release semantics.

### Release notes

Use `feat`, `fix`, and `perf` for user-facing changes. Routine dependency,
build, and CI maintenance should use `chore` or `ci`, which Release Please hides.

Renovate defaults routine updates to `chore`; vulnerability-alert fixes use `fix`.
Mark other consumer-visible bug fixes and breaking changes explicitly.

## Build conventions

`settings.gradle.kts` owns module membership. The root has no production sources.
New Java library modules apply `jsonapi-java-spring-library`; this includes formatting,
Java 21 compilation/testing, JUnit Jupiter, Javadoc, JSpecify, Error Prone/NullAway,
and JaCoCo. Versions belong in `gradle/libs.versions.toml`, shared with `build-logic`.

Mark production packages with JSpecify `@NullMarked` in `package-info.java`, and use
explicit `@Nullable` where necessary. Missing explicit null-marking and nullness
violations fail production compilation.

Executable library modules must meet fixed 80% line and 80% branch coverage through
`check`. XML and HTML reports are generated under each module's `build/reports/jacoco`.
Missing coverage data fails the check when production classes exist. Do not change
thresholds to fit measured coverage. A module with no executable production code may
explicitly disable `jacocoTestCoverageVerification`, with a documented justification;
this also exempts it from the missing-data guard. There are no exemptions initially.

Normal dependencies resolve only from Maven Central. Do not introduce `mavenLocal()`,
local jsonapi-java composites, or source substitution. The Plugin Portal is used only
to resolve build tooling. Publication/signing is opt-in through
`jsonapi-java-spring-publish`; never apply it to application examples. See
[release lifecycle](docs/release.md) for the release flow and recovery notes.

The published minimums are Spring Framework 7.0.9 for WebMVC and Spring Boot 4.1.2
for the starter. Run `./gradlew clean build -PspringTestVersion=current` to test the adapter
and Boot example against `spring-current` and `boot-current` in the
[version catalog](gradle/libs.versions.toml). The default is `minimum`; other values are
rejected. Both paths run in the CI matrix; only minimum runs Sonar.
Renovate can advance the test targets to stable patch and minor releases within Spring
Framework 7 and Spring Boot 4. These tests do not change published support guarantees;
changing a minimum requires a maintainer decision.

The non-published `examples/jackson3-webmvc` module reuses library quality conventions,
including the unchanged coverage thresholds, but supplies application-owned Jackson 3
wiring. It always uses `spring-current`, independently of `springTestVersion`.
CI's minimum leg runs the full root build (including this consumer); its current leg
runs `:jsonapi-java-spring-webmvc:build :examples:boot-webmvc:build -PspringTestVersion=current`.
The Boot example exercises the minimum/current Boot BOMs; run it with `:examples:boot-webmvc:run`.

## Repository documentation

Update [architecture](docs/architecture.md) in the same PR when changing repository
boundaries, module ownership, compatibility, or other durable contracts. Add or
supersede an [ADR](docs/adr/README.md) for consequential architectural decisions;
routine fixes do not need one.

## SonarCloud

The root config targets SonarCloud organization `kazemek`, project
`kazforge_jsonapi-java-spring`, bound to this GitHub repository. Use CI-based analysis
in SonarCloud (disable automatic analysis) and keep the repository's `SONAR_TOKEN`
secret authorized to analyze this project.

Like `jsonapi-java`, the Sonar plugin/version lives in the version catalog, configuration
lives at the root, coverage comes from existing JaCoCo XML reports, and the Java 21 CI
path runs `sonar` after the build, waits for the Quality Gate, then runs the reused
`check-new-code-issues.sh --list` check. It fails closed on API/JSON errors or any
unresolved issue in the new-code period, not on historical/global issue totals.

Scans run on same-repository PRs as a pre-merge gate, with the issue check scoped to
the PR number, and on pushes to `main` using the default-branch new-code period.
Fork PRs explicitly skip all Sonar steps and receive no Sonar credentials. Tokens are
scoped to the trusted Sonar steps, not the normal build. No privileged PR follow-up
workflow is introduced. Normal
`./gradlew clean build` never runs Sonar or needs a token; formatting, compiler/nullness,
tests, and JaCoCo's 80/80 verification remain authoritative. Jackson-specific CPD/source
exclusions and unrelated security tooling are not copied. CycloneDX and publication/signing
apply only to the published WebMVC and starter modules, not to examples.
Modules with executable production code supply coverage reports through the library convention.

Files use UTF-8 and LF, except Windows `.bat`/`.cmd` scripts use CRLF. Keep the wrapper
JAR committed and update its distribution checksum whenever updating Gradle.
