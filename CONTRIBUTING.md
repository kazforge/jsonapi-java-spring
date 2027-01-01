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
./gradlew :jsonapi-java-spring-webmvc:build :examples:boot-webmvc:build :jsonapi-java-springdoc:build -PspringTestVersion=current
```

For Markdown-only changes, check headings, links, and examples. All applicable CI checks must pass.

## Open a pull request

Target `main`. Keep the change focused, add tests where they matter, and say what you checked. Use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/#specification) for PR titles and commit messages.

Use `fix` for Renovate vulnerability-alert updates so they trigger a patch release and appear in the release notes.

## Dependency verification

For dependency or wrapper updates, run the same refresh as Renovate:

```bash
sh gradle/refresh-verification-metadata.sh
```

The refresh updates [`gradle/verification-metadata.xml`](gradle/verification-metadata.xml)
in place for the default, minimum, and current Spring graphs, including IDE sources and Javadoc.
It pins the Gradle source ZIP using Gradle's published checksum. Review new checksums
against publisher evidence when available and investigate any alternate checksum.
Test against released Core artifacts from Maven Central, not `mavenLocal()` or a local Core checkout.
