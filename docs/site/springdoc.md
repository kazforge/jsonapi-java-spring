---
title: "OpenAPI with Springdoc"
description: "Generate OpenAPI 3.1 schemas for JSON:API endpoints in Spring Boot MVC."
---

# OpenAPI with Springdoc {#springdoc}

How will an API client see your `Article` return type? OpenAPI should show a
document with `data` and `attributes`, even though the method returns a Java record.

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

Run the version of the [article controller](getting-started.md#create-an-article) that maps `GET /articles/{id}`. Inspect the response schema at `/v3/api-docs`.

```bash
curl -fsS http://localhost:8080/v3/api-docs |
  jq '.paths["/articles/{id}"].get.responses["200"].content["application/vnd.api+json"].schema'
```

Follow `#/components/schemas/JsonApi.Article.ResponseDocument` in the same document
to see how the response wraps the article.

For Swagger UI, align the Springdoc versions. For example, on Boot 4.2.1 you can use
Springdoc 3.3.0 for both the WebMVC API and
`org.springdoc:springdoc-openapi-starter-webmvc-ui`. Open `/swagger-ui/index.html`.

## Generated schemas {#operation-schemas}

Only `@JsonApiEndpoint` handlers use JSON:API documents. Other MVC handlers keep their
Springdoc schemas. OpenAPI 3.1 describes resource and collection responses, single-resource
POST, typed PATCH and [relationship linkage](relationships.md). Component names use the DTO
and its role, for example `JsonApi.Article.ResponseDocument`. DTOs with the same class name
use their qualified names. Nested attribute objects, such as a delivery address, reuse
Springdoc’s value schemas under `attributes`; they are not included resources. Requests use
the active validation groups and distinguish omitted PATCH fields from explicit `null`.
Generated typed PATCH schemas list only attributes and relationship linkage Core can bind.
A nested `PatchPresence<T>` field is optional and uses the schema of `T` for supplied values.

### Validation constraints

String `@Size` counts UTF-16 units in Java. The schema counts code points, so it halves
the minimum (rounding up) and keeps the maximum. These bounds are approximate.
Only simple ASCII literals and character classes are inferred from `@Pattern`.

### Query parameters

[Typed queries](queries-and-representation.md#typed-query-parameter-binding) use the
`@BindParam` names on your `@JsonApiQueryParams` constructor. Lists use repeated keys.
Pagination metadata and link names are application-defined.

For responses Core can describe, Springdoc documents sparse fieldsets such as
`fields[articles]` for primary and included resource types. It adds `include` when
the runtime permits a visible relationship. Collection handlers that receive
`JsonApiRequestContext` or a query DTO with `JsonApiQuery` also expose `sort`.
These parameters use comma-separated values. Use `@Parameter` to document allowed values.
A sparse fieldset can omit attributes that the full response schema marks as required.

### Hidden fields and response statuses

`@Schema(hidden = true)` leaves MVC binding unchanged. PATCH schemas reject hidden
members along with other undocumented fields.

Declare fixed statuses with `@ResponseStatus` or `@ApiResponse`. For example,
`@ApiResponse(responseCode = "409", description = "Conflict")` documents a conflict
without changing the request or success schema. A dynamic `ResponseEntity` success uses
`2XX`. Each generated [protocol error](validation-and-errors.md) response includes one
example from the MVC error mapping. A response can still contain multiple errors.

## Overrides {#customize-the-documentation}

Use Swagger's `@Schema(example = "News")` on a field to supply an application value.
For a complete request or an application error, use `@ExampleObject` in the
`@Content` of Swagger's `@RequestBody` or `@ApiResponse`. Set `mediaType` to
`application/vnd.api+json`. For PATCH, use the same ID in the path and the example.

Put `@Schema` on the `@JsonApiId` property to describe `data.id` and give example values.
Typed relationships use the target's ID metadata when available. IDs are strings.
For UUIDs, set `@Schema(format = "uuid")` explicitly if that is the format your API sends.

Descriptions and examples can accompany generated schemas. Use an explicit schema for
custom serializers and Java-specific validation patterns. Use Springdoc’s `OpenApiCustomizer` to
add link constraints to one operation or `GlobalOpenApiCustomizer` to apply changes across
all groups. Editing a shared component changes every operation that references it.

If a nested component name still conflicts after Springdoc tries a validation-specific name,
the attribute stays generic. Supply an explicit `@Schema` for that attribute.

If resource mapping fails, Springdoc keeps its request and success schemas. Inferred error
responses can still use JSON:API. Check `com.kazforge.jsonapi.spring.springdoc` logs for details.
