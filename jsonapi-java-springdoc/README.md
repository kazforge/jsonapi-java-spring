# JSON:API for Springdoc

See [OpenAPI with Springdoc](../docs/site/springdoc.md) for setup, supported operations
and Swagger annotations.

## Compatibility

The module compiles against Boot 4.1.2 and Springdoc 3.2.1 (Swagger Core 3 and
Jackson 3). Boot manages the Spring Framework version. CI runs the same HTTP
and OpenAPI tests with the minimum and current Boot/Springdoc pairs in the
[version catalog](../gradle/libs.versions.toml). The current pair is test-only.

Run both with JDK 21.

```bash
./gradlew :jsonapi-java-springdoc:build
./gradlew :jsonapi-java-springdoc:build -PspringTestVersion=current
```
