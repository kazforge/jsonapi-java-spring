# Repository guide

## Scope and contracts

Start with the [module map](docs/architecture.md#repository-structure) and
[Gradle settings](settings.gradle.kts). Use the [Spring guide](docs/site/index.md)
for usage, `package-info.java` for package contracts, and the
[architecture decisions](docs/adr/README.md) for rationale.

## Engineering

- Prefer the smallest readable solution using standard APIs and Spring's built-in extension
  points. Identify the specific gap before adding a workaround or infrastructure.
- Look for code to delete first when refactoring. Reuse logic where it stays readable and
  preserves behavior. Add abstractions only for a demonstrated need.
- Always use braces for control structures. Preserve supported public behavior unless the task
  calls for a contract change. Test observable changes at the relevant MVC, Boot, or OpenAPI entry point.

## Verification

See [setup](CONTRIBUTING.md#set-up) and [local checks](CONTRIBUTING.md#check-your-change),
including the current-version check for MVC wiring or Spring dependency changes.
For a focused MVC test, use `./gradlew :jsonapi-java-spring-webmvc:test --tests '*JsonApiProtocolTest'`.

Local builds are token-free. Sonar runs on trusted paths in [Java CI](.github/workflows/build.yml).
Keep required CI checks and [dependency verification](CONTRIBUTING.md#dependency-verification) enabled.
For Markdown-only changes, review headings, links, and affected examples. Skip Gradle.

## Documentation

Write in plain English and lead with the reader's task. Public Javadoc states the contract,
including surprising behavior, constraints, errors, ownership, and null semantics.
Internal comments explain why.
Give each fact one canonical home. Use the [documentation index](docs/README.md) to find it.
Link to existing explanations and preserve useful rationale, runnable examples, and release markers.
Update docs when the reader's task or contract changes.

## Boundaries

- Adapt HTTP only for `@JsonApiEndpoint` handlers. Preserve ordinary MVC behavior and delegate
  JSON:API semantics to Core. Use trusted route identity for resource PATCH. Keep authorization,
  query execution, and persistence in the application. See [request handling](docs/architecture.md#request-boundary).
- Keep [standalone WebMVC](docs/architecture.md#dependency-boundary) independent of Boot and Jackson.
  In the [Boot starter](docs/adr/0012-boot-managed-webmvc-starter.md#decision), respect application-owned
  MVC wiring and runtime or converter beans. Keep [Springdoc](jsonapi-java-springdoc/README.md) opt-in
  and its OpenAPI schemas aligned with actual MVC behavior.
- Use released Core artifacts. Preserve the [supported compatibility floors](docs/architecture.md#compatibility)
  and keep forward-compatibility targets from becoming consumer requirements. See the
  [version catalog](gradle/libs.versions.toml).
- Get maintainer authorization before merging or releasing.
