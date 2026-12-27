---
title: "OpenAPI with Springdoc"
description: "Generate OpenAPI 3.1 schemas for JSON:API endpoints in Spring Boot MVC."
---

# OpenAPI with Springdoc {#springdoc}

Add the Springdoc module alongside the [Boot starter](getting-started.md#configure-the-application)
at the same version. It includes Springdoc's WebMVC API. Use Boot's BOM to manage dependencies.

<!-- x-release-please-start-version -->

=== "Gradle Kotlin DSL"

    ```kotlin
    implementation("com.kazforge:jsonapi-java-springdoc:1.2.0")
    ```

=== "Maven"

    ```xml
    <dependency>
        <groupId>com.kazforge</groupId>
        <artifactId>jsonapi-java-springdoc</artifactId>
        <version>1.2.0</version>
    </dependency>
    ```

<!-- x-release-please-end -->

Start the [article controller](getting-started.md#implement-a-first-controller) and inspect
`/v3/api-docs`. Follow the schema's `$ref` into `components.schemas` to see the response document.

```bash
curl -fsS http://localhost:8080/v3/api-docs |
  jq '.paths["/articles/{id}"].get.responses["200"].content["application/vnd.api+json"].schema'
```

For Swagger UI on Boot 4.2.1, use Springdoc 3.3.0 for both the WebMVC API and
`org.springdoc:springdoc-openapi-starter-webmvc-ui`. Open `/swagger-ui/index.html`.

## Generated schemas {#operation-schemas}

Only `@JsonApiEndpoint` handlers use JSON:API documents. Other MVC handlers keep their
Springdoc schemas. OpenAPI 3.1 describes resource and collection responses, single-resource
POST, typed PATCH and [relationship linkage](relationships.md). Component names use the DTO
and its role, for example `JsonApi.Article.ResponseDocument`. DTOs with the same class name
use their qualified names. Nested attribute objects, such as a delivery address, reuse
Springdoc’s value schemas under `attributes`; they are not included resources. Requests use
the active validation groups and distinguish omitted PATCH fields from explicit `null`.
If a nested PATCH object has its own `PatchPresence` members, supply its schema with `@Schema`.

String `@Size` counts UTF-16 units in Java. The schema counts code points, so it halves
the minimum (rounding up) and keeps the maximum. These bounds are approximate.
Only simple ASCII literals and character classes are inferred from `@Pattern`.

[Typed queries](queries-and-representation.md#typed-query-parameter-binding) use the
`@BindParam` names on your `@JsonApiQueryParams` constructor. Lists use repeated keys.
A raw `JsonApiQuery` adds no parameters. Pagination metadata and link names are application-defined.
The schema for `included` follows visible relationships allowed by the configured `JsonApi`
runtime. `@Schema(hidden = true)` leaves MVC binding unchanged. PATCH schemas reject hidden
members along with other undocumented fields.

Declare fixed statuses with `@ResponseStatus` or `@ApiResponse`. For example,
`@ApiResponse(responseCode = "409", description = "Conflict")` documents a conflict
without changing the request or success schema. A dynamic `ResponseEntity` success uses
`2XX`. The module also documents [protocol errors](validation-and-errors.md).

## Overrides {#customize-the-documentation}

Use Swagger's `@Schema` on individual fields and `@Content` for a specific media type.
Descriptions and examples can accompany generated schemas. Use an explicit schema for
custom serializers and Java-specific validation patterns. For final programmatic changes,
use an `OpenApiCustomizer` or a `GlobalOpenApiCustomizer` for all groups. Editing a shared
component changes every operation that references it.

For example, the Demo always returns `self`, `first` and `last` on article pages.
The first page omits `prev` and the last omits `next`. Use `allOf` to combine the
generated response schema with these payload constraints for just this operation.

```java
@Bean
OpenApiCustomizer articlePagination() {
  return api -> {
    var response = api.getPaths().get("/articles").getGet().getResponses().get("200");
    var media = response.getContent().get(JsonApi.MEDIA_TYPE);
    var links = new ObjectSchema();
    for (String name : List.of("self", "first", "last", "prev", "next")) {
      links.addProperty(name, new StringSchema().format("uri-reference"));
    }
    links.setRequired(List.of("self", "first", "last"));
    var page = new ObjectSchema().addAllOfItem(media.getSchema());
    media.schema(page.addProperty("links", links).addRequiredItem("links"));
  };
}
```

If a nested component name still conflicts after Springdoc tries a validation-specific name,
the attribute stays generic. Supply an explicit `@Schema` for that attribute.

If resource mapping fails, Springdoc keeps its request and success schemas. Inferred error
responses can still use JSON:API. Check `com.kazforge.jsonapi.spring.springdoc` logs for details.
