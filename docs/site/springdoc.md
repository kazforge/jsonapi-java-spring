---
title: "OpenAPI with Springdoc"
description: "Generate OpenAPI 3.1 schemas for JSON:API endpoints in Spring Boot MVC and inspect them in Swagger UI."
---

# Document JSON:API endpoints with Springdoc {#springdoc}

The optional `jsonapi-java-springdoc` module generates OpenAPI 3.1 schemas for
[JSON:API 1.1 documents](https://jsonapi.org/format/1.1/#document-structure) served by
`@JsonApiEndpoint` handlers. Springdoc documents other MVC handlers as usual.

## Add the module {#add-the-module}

Use Java 21 or later with Spring Boot MVC (Servlet). The minimum tested versions are
Spring Boot **4.1.2** and Springdoc **3.2.1**.

Add the starter and the Springdoc module at the same version. The starter configures MVC
and Jackson 3. The module includes Springdoc's WebMVC API.

These examples assume your application already uses the Spring Boot BOM for dependency
management ([Gradle guidance](https://docs.spring.io/spring-boot/gradle-plugin/managing-dependencies.html)).

=== "Gradle Kotlin DSL"

    <!-- x-release-please-start-version -->

    ```kotlin
    dependencies {
        implementation("com.kazforge:jsonapi-java-spring-boot-starter:1.2.0")
        implementation("com.kazforge:jsonapi-java-springdoc:1.2.0")
    }
    ```

    <!-- x-release-please-end -->

=== "Maven"

    <!-- x-release-please-start-version -->

    ```xml
    <dependencies>
        <dependency>
            <groupId>com.kazforge</groupId>
            <artifactId>jsonapi-java-spring-boot-starter</artifactId>
            <version>1.2.0</version>
        </dependency>
        <dependency>
            <groupId>com.kazforge</groupId>
            <artifactId>jsonapi-java-springdoc</artifactId>
            <version>1.2.0</version>
        </dependency>
    </dependencies>
    ```

    <!-- x-release-please-end -->

## Inspect an endpoint {#inspect-an-endpoint}

The [article controller](getting-started.md#implement-a-first-controller) already uses
`@JsonApiEndpoint`. Start the application and open `/v3/api-docs`. On the default port,
use `jq` to inspect the response schema for `GET /articles/{id}`.

```bash
curl -fsS http://localhost:8080/v3/api-docs |
  jq '.paths["/articles/{id}"].get.responses["200"].content["application/vnd.api+json"].schema'
```

The article title appears under `data.attributes.title`.

### Optional Swagger UI {#swagger-ui}

For the tested Boot **4.2.1** and Springdoc **3.3.0** setup, add the matching UI starter:

=== "Gradle Kotlin DSL"

    ```kotlin
    runtimeOnly("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0")
    ```

=== "Maven"

    Add `springdoc-openapi-starter-webmvc-api` and
    `springdoc-openapi-starter-webmvc-ui` at version `3.3.0` to keep the API and UI aligned.

Restart the application and open `/swagger-ui/index.html`.

## What the schemas describe {#operation-schemas}

- [Resource operations](resources-and-patch.md) cover GET for individual resources and collections,
  POST for a single resource and typed PATCH. Jackson supplies the JSON names for records,
  JavaBeans and immutable classes. Request schemas follow the active validation groups and
  distinguish omitted PATCH attributes from explicit `null`.
- [Relationship linkage](relationships.md) supports GET and PATCH for to-one and to-many
  relationships, plus POST and DELETE for to-many. Empty linkage is `null` for to-one and `[]` for
  to-many. The generated `included` schema uses the Spring `RepresentationPolicy` bean. If you
  provide a custom `JsonApi` runtime, expose the same policy used to build it as that bean; without
  it, Springdoc cannot infer the runtime's effective policy.
- [Typed queries](queries-and-representation.md#typed-query-parameter-binding) use the
  `@BindParam` names on your `@JsonApiQueryParams` constructor. Lists use repeated keys.
  A raw `JsonApiQuery` adds no parameters. Pagination `meta` and `links` stay generic.
- [Errors](validation-and-errors.md) include protocol responses and declared application errors.
  A bodyless DELETE returning `ResponseEntity<Void>` uses `2XX` unless a status is declared.
  For a fixed 204, use `@ResponseStatus(HttpStatus.NO_CONTENT)` on a `void` handler.

## Customize the documentation {#customize-the-documentation}

Use Swagger's `@Schema` to describe an attribute and give an example. Here it documents the
author's name on the [Person record](getting-started.md#define-the-resource-dtos) returned by
`GET /articles/{id}/author`.

```java
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonApiResource(type = "people")
public record Person(
    @JsonApiId String id,
    @JsonApiAttribute @Schema(description = "Display name", example = "Ada Lovelace") String name) {}
```

Use `@Operation` for summaries and `@Parameter` for query details. If a handler can return a
conflict, add `@ApiResponse(responseCode = "409", description = "Conflict")`. The generated
request and success schemas stay intact. Each `@Content` schema applies to its own media type.
For example, a request body can declare an XML schema and supply only an example for
`application/vnd.api+json`. The JSON:API entry keeps the example and gets a generated schema.

For an attribute that does not track omission, `@Schema(requiredMode = REQUIRED)` and
`NOT_REQUIRED` take precedence over the deprecated `required` flag and validation constraints.
With `AUTO`, either `required = true` or an active non-null constraint makes the attribute required.

To set a final response status or schema programmatically, use an `OpenApiCustomizer` after
operation generation (`GlobalOpenApiCustomizer` for all groups). An earlier operation customizer
can produce the same response as Springdoc's default. In that case the integration cannot tell
who supplied it and may still convert it to the JSON:API schema or a dynamic status.

If a schema is missing, check the application log for a warning. Enable `DEBUG` for
`com.kazforge.jsonapi.spring.springdoc` to see mapping limitations.
