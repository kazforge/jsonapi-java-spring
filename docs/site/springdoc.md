---
title: "OpenAPI with Springdoc"
description: "Generate OpenAPI 3.1 schemas for JSON:API endpoints in Spring Boot MVC."
---

# OpenAPI with Springdoc {#springdoc}

Start with the [fixed article controller](getting-started.md#implement-a-first-controller).
You can try its GET in Swagger UI without a database or a service.

Alongside the [Boot starter](getting-started.md#configure-the-application), add
Springdoc's UI starter and the JSON:API integration. This example uses Boot 4.2.1
with its BOM and Springdoc 3.3.1. The UI starter brings in the WebMVC API.

=== "Gradle Kotlin DSL"

    ```kotlin
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1")
    ```

=== "Maven"

    ```xml
    <dependency>
        <groupId>org.springdoc</groupId>
        <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
        <version>3.3.1</version>
    </dependency>
    ```

Use the same version of `jsonapi-java-springdoc` as your JSON:API starter.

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

Start the application and open [Swagger UI](http://localhost:8080/swagger-ui/index.html).
Expand **GET /articles/42**, click **Try it out**, then **Execute**.
Under **Server response**, look for 200 and this response body.

```json
{
  "data": {
    "type": "articles",
    "id": "42",
    "attributes": {"title": "Working with JSON:API"},
    "relationships": {"author": {"data": {"type": "people", "id": "7"}}}
  }
}
```

Now open **Schema** under the documented 200 response. Compare the title and
author with the values above. **Example Value** shows a generated sample.
**Server response** shows what the controller actually returned.

## Generated schemas {#operation-schemas}

Expand `data` in the GET response schema. Under `attributes`, the title is a string.
Under `relationships.author`, `data` can be a `people` identifier or `null`.

??? example "Inspect the response schema with jq"

    Save the [OpenAPI document](http://localhost:8080/v3/api-docs) as `openapi.json`.
    Refresh the file after each restart if you want to run the other `jq` examples.

    ```bash
    curl -fsS http://localhost:8080/v3/api-docs -o openapi.json
    ```

    Follow the two references from the GET response to the article resource.

    ```bash
    jq -c '.paths["/articles/42"].get.responses["200"].content["application/vnd.api+json"].schema,
           .components.schemas["JsonApi.Article.ResponseDocument"].properties.data' openapi.json
    ```

    ```text
    {"$ref":"#/components/schemas/JsonApi.Article.ResponseDocument"}
    {"$ref":"#/components/schemas/JsonApi.Article.ResponseResource"}
    ```

    Inspect the title and the author's identifier.

    ```bash
    jq -c '.components.schemas["JsonApi.Article.ResponseResource"].properties |
           .attributes.properties.title,
           (.relationships.properties.author.properties.data | .type, .properties)' openapi.json
    ```

    ```text
    {"type":"string"}
    ["object","null"]
    {"type":{"type":"string","enum":["people"]},"id":{"type":"string"}}
    ```

### Create an article and change its title

Switch to the [controller with a service](getting-started.md#create-an-article)
and add [`ArticlePatch`](resources-and-patch.md#partial-updates-with-patchpresence)
and its [PATCH handler](resources-and-patch.md#declare-trusted-route-identity).

Use [`ById<Person, String>`](resources-and-patch.md#typed-relationships) for the author
so Springdoc can infer the target type `people`. Import
`com.kazforge.jsonapi.mapping.ResourceReference.ById` and update the two fields.

```java
// ArticleCreateRequest
@JsonApiRelationship @Nullable ById<Person, String> author

// ArticlePatch
@JsonApiRelationship PatchPresence<ById<Person, String>> author
```

In the service's `authorPatch` parameter and both switch cases, replace `ResourceIdentifier`
with `ById<Person, String>`. Use `identifier.id()` to look up a supplied author.

Restart the application and reload Swagger UI. With Ada available as person `7`,
expand **POST /articles**, click **Try it out**, select `application/vnd.api+json` and
replace the sample body with this request. Click **Execute**.

```json
{
  "data": {
    "type": "articles",
    "attributes": {"title": "Working with JSON:API"},
    "relationships": {"author": {"data": {"type": "people", "id": "7"}}}
  }
}
```

Copy `data.id` from the 201 response. Under **PATCH /articles/{id}**, click
**Try it out**. Enter that ID in the path and the body (here `42`), then
click **Execute**.

```json
{
  "data": {
    "type": "articles",
    "id": "42",
    "attributes": {"title": "Revised JSON:API guide"}
  }
}
```

The 200 response has the revised title and still identifies Ada as the author.

Only `id` and `type` are required on the PATCH resource. A supplied title must be
nonblank. To clear the author, send `"author":{"data":null}` inside `relationships`.

??? example "Check the POST and PATCH schemas with jq"

    Refresh [openapi.json](http://localhost:8080/v3/api-docs) and compare the two request bodies.

    ```bash
    jq -c '(.paths["/articles"].post, .paths["/articles/{id}"].patch) |
           .requestBody.content["application/vnd.api+json"].schema' openapi.json
    ```

    ```text
    {"$ref":"#/components/schemas/JsonApi.ArticleCreateRequest.Create.ServerId.Group-DefaultDocument"}
    {"$ref":"#/components/schemas/JsonApi.ArticlePatch.Patch.Group-DefaultDocument"}
    ```

    Check the required fields, the title constraint and the allowed types for the author.

    ```bash
    jq -c '.components.schemas["JsonApi.ArticlePatch.Patch.Group-DefaultResource"] |
           .required, .properties.attributes.properties.title,
           .properties.relationships.properties.author.properties.data.type' openapi.json
    ```

    ```text
    ["id","type"]
    {"type":"string","allOf":[{"pattern":"[^\\t-\\r ]"}],"minLength":1}
    ["object","null"]
    ```

### Query parameters

Add [`search`](queries-and-representation.md#typed-query-parameter-binding) and the
[author include policy](queries-and-representation.md#include-related-resources).
Restart and open **GET /articles** in Swagger UI. Under **Parameters**, find
`page[size]`. Its range of 1 to 100 comes from `@Min` and `@Max` on `ArticleQuery`.

??? example "List the query parameters with jq"

    Refresh [openapi.json](http://localhost:8080/v3/api-docs) to pick up the collection endpoint.

    ```bash
    jq -c '.paths["/articles"].get.parameters |
           (map(.name), (.[] | select(.name == "page[size]").schema))' openapi.json
    ```

    ```text
    ["filter[status]","page[number]","page[size]","fields[articles]","fields[people]","include","sort"]
    {"type":"integer","format":"int32","maximum":100,"minimum":1}
    ```

Springdoc uses the `@BindParam` names
on the `@JsonApiQueryParams` constructor. Lists use repeated keys.
Your application chooses the pagination metadata and link names.

For responses Core can describe, Springdoc documents sparse fieldsets such as
`fields[articles]` for primary and included resource types. It adds `include` when
the runtime permits a visible relationship. Collection handlers that receive
`JsonApiRequestContext` or a query DTO with `JsonApiQuery` also expose `sort`.
These parameters use comma-separated values. Use `@Parameter` to document allowed values.
A sparse fieldset can omit attributes that the full response schema marks as required.

## Overrides {#customize-the-documentation}

Give the GET example a recognizable title. In `Article.java`, import
`io.swagger.v3.oas.annotations.media.Schema` and annotate the title component.

```java
@JsonApiAttribute @Schema(example = "Working with JSON:API") String title,
```

Restart and reload the GET in Swagger UI. **Example Value** now shows
`"title": "Working with JSON:API"`.

??? example "Find the example in the OpenAPI document with jq"

    Refresh [openapi.json](http://localhost:8080/v3/api-docs) and inspect the shared title field.

    ```bash
    jq -c '.components.schemas["JsonApi.Article.ResponseResource"]
           .properties.attributes.properties.title' openapi.json
    ```

    ```text
    {"type":"string","example":"Working with JSON:API"}
    ```

For a complete request or an application error, use `@ExampleObject` in the
`@Content` of Swagger's `@RequestBody` or `@ApiResponse`. Set `mediaType` to
`application/vnd.api+json`.

Put `@Schema` on the `@JsonApiId` property to describe `data.id` and give example values.
Typed relationships use the target's ID metadata when available. IDs are strings.
For UUIDs, set `@Schema(format = "uuid")` explicitly if that is the format your API sends.

### Hidden fields and response statuses

`@Schema(hidden = true)` leaves MVC binding unchanged. PATCH schemas reject hidden
members along with other undocumented fields.

Declare fixed statuses with `@ResponseStatus` or `@ApiResponse`. For example,
`@ApiResponse(responseCode = "409", description = "Conflict")` documents a conflict
without changing the request or success schema. A dynamic `ResponseEntity` success uses
`2XX`. Each generated [protocol error](validation-and-errors.md) response includes one
example from the MVC error mapping. A response can still contain multiple errors.

### Validation constraints

Requests use the active validation groups. Typed PATCH schemas list only
attributes and relationship linkage Core can bind. A nested `PatchPresence<T>`
field is optional and uses the schema of `T` for supplied values.

String `@Size` counts UTF-16 units in Java. The schema counts code points, so it halves
the minimum (rounding up) and keeps the maximum. These bounds are approximate.
Only simple ASCII literals and character classes are inferred from `@Pattern`.

### When a schema needs more detail

Only `@JsonApiEndpoint` handlers get JSON:API schemas for resources, collections,
single-resource POST, typed PATCH and [relationship linkage](relationships.md).
Other MVC handlers keep their Springdoc schemas. Component names combine the DTO
and its role. Classes with the same name use qualified names. Nested attribute
objects reuse Springdoc's value schemas under `attributes` and stay there even
when a response includes related resources.

Descriptions and examples can accompany generated schemas. Use an explicit schema for
custom serializers and Java-specific validation patterns. Use Springdoc’s `OpenApiCustomizer` to
add link constraints to one operation or `GlobalOpenApiCustomizer` to apply changes across
all groups. Editing a shared component changes every operation that references it.

If a nested component name still conflicts after Springdoc tries a validation-specific name,
the attribute stays generic. Supply an explicit `@Schema` for that attribute.

If resource mapping fails, Springdoc keeps its request and success schemas. Inferred error
responses can still use JSON:API. Check `com.kazforge.jsonapi.spring.springdoc` logs for details.
