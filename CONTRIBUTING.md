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

For Markdown-only changes, check headings, links, and examples. All applicable CI checks must pass. The local build needs no Sonar token.

## Open a pull request

Target `main`. Keep the change focused, add tests where they matter, and say what you checked. Use [Conventional Commits](docs/adr/0006-independent-spring-release-lifecycle.md#decision) for PR titles and commit messages.

Use `fix` for Renovate vulnerability-alert updates so they trigger a patch release and appear in the release notes.

## Dependency verification

Keep checksum verification enabled. Include any required changes to [verification metadata](gradle/verification-metadata.xml) when updating dependencies. Test against released Core artifacts from Maven Central, not `mavenLocal()` or a local Core checkout.
