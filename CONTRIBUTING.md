# Contributing

## Set up

Install Git and JDK 21, fork the repo, and create a branch. Use the Gradle wrapper; you do not need to install Gradle separately.

## Check your change

For source or build changes, run:

```bash
./gradlew spotlessApply
./gradlew clean spotlessCheck build
```

For changes to MVC wiring or Spring dependencies, also run the current-version leg from [Java CI](.github/workflows/build.yml):

```bash
./gradlew :jsonapi-java-spring-webmvc:build :examples:boot-webmvc:build -PspringTestVersion=current
```

For Markdown-only changes, check headings, links, and examples. All applicable CI checks must pass.

## Open a pull request

Target `main`. Keep the change focused, add tests where they matter, and say what you checked. Use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/#specification) for PR titles and commit messages.

Use `fix` for Renovate vulnerability-alert updates so they trigger a patch release and appear in the release notes.

## Dependency verification

Keep checksum verification enabled. Include any required changes to [verification metadata](gradle/verification-metadata.xml) when updating dependencies. Use released Core artifacts from Maven Central by default. For a paired review, see the opt-in workflow below.

## Review snapshots

Use **Publish review snapshots** in Actions on a protected branch of this repository.
Review the complete commit first. Select that branch and paste its full SHA into
`commit`. The job checks out the matching dispatch SHA, runs the build with
strict dependency verification, then uses the existing Central Portal user token
only for Gradle's snapshot publication step. Enable snapshots for `com.kazforge`
in the [Portal](https://central.sonatype.org/publish/publish-portal-snapshots/)
before the first authorized upload. These artifacts are public, replaceable and
temporary. Record the full commit and use a fresh coordinate for every revision.

For a local rehearsal from a clean checkout with JDK 21, run

```sh
./gradlew --dependency-verification=strict -PsnapshotCommit="$(git rev-parse HEAD)" -PuploadSnapshots=false publishAllPublicationsToCentralSnapshotsRepository
```

This writes `com.kazforge` publications at `0.0.0-<full-sha>-SNAPSHOT` under
`build/snapshots/`. The POM SCM tag records the commit. Release builds keep
the checked-in version and the signed staging path. Stable publication rejects
snapshot references in Maven and Gradle metadata. The publish log includes
SHA-256 checksums for primary JARs, POMs and Gradle module metadata.

For Spring, leave `coreCommit` empty to build against released Core. For a paired
review, publish Core first and supply its full SHA. Locally use
`-PcoreSnapshot="$CORE_SHA"` for the same selection. Only the five Core modules
at that exact version resolve from the snapshot repository.

Before dispatching a paired build, pin the exact Core checksums in the reviewed
Spring branch. Run `./gradlew -PcoreSnapshot="$CORE_SHA" --write-verification-metadata sha256 build`
in an isolated checkout, verify the new entries against the Core publish log and
review the diff before committing it. Missing or mismatched checksums must fail
the strict build. Never add a broad trust rule for snapshots.
