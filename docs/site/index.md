---
title: "JSON:API 1.1 for Spring WebMVC"
description: "Choose the Spring Boot starter or standalone WebMVC adapter for JSON:API 1.1 servlet endpoints."
---

# JSON:API 1.1 for Spring WebMVC {#jsonapi-java-spring}

To serve [JSON:API 1.1](https://jsonapi.org/format/1.1/) from Spring MVC, put
`@JsonApiEndpoint` on a controller or just the handler you want to use.

```java
@JsonApiEndpoint
@GetMapping("/{id}")
public Article get(@PathVariable("id") String id) {
    return articleService.findById(id);
}
```

The adapter negotiates the media type and uses [Core](https://jsonapi.kazforge.com/core/1.3.1/)
to write the returned `Article` as a JSON:API document. On POST and PATCH, it also
binds the request document to your Java objects. Other MVC endpoints keep their
usual behavior.

## Follow the guide {#follow-the-guide}

[Serve your first article with Spring Boot](getting-started.md), then accept a create request
that names Ada as the author. If you configure MVC yourself, start with
[standalone WebMVC](getting-started.md#standalone-webmvc).

| What do you want to do next? | Guide |
| --- | --- |
| Change the title without losing the author | [Resources and PATCH](resources-and-patch.md) |
| Replace the author or add a reviewer | [Relationship linkage](relationships.md) |
| Filter articles and include the author's name | [Queries and representation](queries-and-representation.md) |
| Show a client which field to fix | [Validation and errors](validation-and-errors.md) |
| Use your own runtime or converters | [Configuration](configuration.md) |
| Describe the endpoints in OpenAPI 3.1 | [OpenAPI with Springdoc](springdoc.md) |

## Application boundaries {#application-boundaries}

You choose the routes, authorize requests, run queries and save changes. For example, the
adapter can bind an author's ID from a request. Your service checks whether the person exists
and whether the caller can assign them to the article.

## Release status {#release-status}

<!-- x-release-please-start-version -->

Current release: **[1.2.0][current-release]**.

[current-release]: https://github.com/kazforge/jsonapi-java-spring/releases/tag/v1.2.0

<!-- x-release-please-end -->

The starter and adapter are on [Maven Central](https://central.sonatype.com/namespace/com.kazforge)
and are versioned independently of Core.

## Choose an artifact {#choose-an-artifact}

| Artifact (`com.kazforge`) | When to use it |
| --- | --- |
| `jsonapi-java-spring-boot-starter` | **Spring Boot servlet MVC:** the starter includes the matching adapter and configures it with Boot's Jackson 3 mapper. |
| `jsonapi-java-spring-webmvc` | **Standalone WebMVC:** supply your own `JsonApi` runtime and register the adapter in your MVC configuration. No Boot or Jackson dependency is required by the adapter itself. |

## Compatibility {#compatibility}

| Requirement | Verified baseline |
| --- | --- |
| Java | 21+ |
| Servlet API | Jakarta Servlet 6.1 |
| Validation API | Jakarta Validation 3.1 |
| Spring Boot (starter) | **4.1.x** (minimum **4.1.2**) |
| Spring Framework (standalone WebMVC) | **7.0.x** (minimum **7.0.9**) |
| Verified Core baseline (`jsonapi-java-*`) | **1.3.1** (included transitively) |
| Jackson 3 runtime (`jsonapi-java-jackson3`) | `jackson-databind` **3.1.7+** |
