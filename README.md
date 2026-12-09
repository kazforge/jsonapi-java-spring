# jsonapi-java-spring

Serve [JSON:API 1.1](https://jsonapi.org/format/1.1/) from Spring MVC controllers on Java 21 or later. Annotate an endpoint with `@JsonApiEndpoint` to use the adapter. Other controllers keep their usual Spring MVC behavior.

## Get started

Choose an artifact from Maven Central under `com.kazforge`:

| Artifact | When to use it |
| --- | --- |
| `jsonapi-java-spring-boot-starter` | Spring Boot servlet MVC. The starter configures the adapter and Jackson 3 runtime. |
| `jsonapi-java-spring-webmvc` | Standalone Spring MVC. Supply a [jsonapi-java](https://github.com/kazforge/jsonapi-java) runtime and register the MVC adapter. |

[Build your first endpoint](docs/site/getting-started.md) · [Compatibility](docs/site/index.md#compatibility-compatibility) · [Documentation portal](https://jsonapi.kazforge.com/spring/)

## Examples

- [Spring Boot](examples/boot-webmvc/): a runnable application using the starter.
- [Standalone WebMVC](examples/jackson3-webmvc/README.md): explicit MVC and Jackson 3 setup.

## Contribute

[Build and contribute](CONTRIBUTING.md) · [Report a vulnerability](SECURITY.md) · [Maintainer docs](docs/README.md)

## License

[Apache License 2.0](LICENSE).
