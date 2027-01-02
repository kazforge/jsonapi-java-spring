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
author with the values above. **Example Value** is a generated illustration.
**Server response** shows what the controller actually returned.

## Generated schemas {#operation-schemas}

Save the [OpenAPI 3.1 document](http://localhost:8080/v3/api-docs). Run this
command again after each restart. The `jq` excerpts show one selected value per line.

```bash
curl -fsS http://localhost:8080/v3/api-docs -o openapi.json
```

### Follow the article from the response to the title

The GET points to a document. Its `data` property points to a reusable resource.

```bash
jq -c '.paths["/articles/42"].get.responses["200"].content["application/vnd.api+json"].schema,
       .components.schemas["JsonApi.Article.ResponseDocument"].properties.data' openapi.json
```

```text
{"$ref":"#/components/schemas/JsonApi.Article.ResponseDocument"}
{"$ref":"#/components/schemas/JsonApi.Article.ResponseResource"}
```

The title is a string. The author can be absent. When present, the identifier
names a resource of type `people`.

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
and add the [PATCH handler](resources-and-patch.md#declare-trusted-route-identity).
Keep `@JsonApiPatchTarget("articles")`. Use a [typed author reference](resources-and-patch.md#typed-relationships)
in both request records. Import `com.kazforge.jsonapi.mapping.ResourceReference.ById`
and replace just the last component in each record.

```java
// ArticleCreateRequest
@JsonApiRelationship @Nullable ById<Person, String> author

// ArticlePatch
@JsonApiRelationship PatchPresence<ById<Person, String>> author
```

Use `ById<Person, String>` in the service's `authorPatch` parameter and both
switch cases. For either request, resolve a supplied person by `identifier.id()`.
Restart, refresh `openapi.json` and check the request schemas.

```bash
jq -c '(.paths["/articles"].post, .paths["/articles/{id}"].patch) |
       .requestBody.content["application/vnd.api+json"].schema' openapi.json
```

```text
{"$ref":"#/components/schemas/JsonApi.ArticleCreateRequest.Create.ServerId.Group-DefaultDocument"}
{"$ref":"#/components/schemas/JsonApi.ArticlePatch.Patch.Group-DefaultDocument"}
```

Reload Swagger UI. With Ada available as person `7`, expand **POST /articles**,
click **Try it out**, select `application/vnd.api+json` and replace the sample
body with this request. Click **Execute**.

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
Check which fields are required, what constrains the title and whether you
can clear the author.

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

Only `id` and `type` are required on the resource. A supplied title must be
nonblank. To clear the author, send `"author":{"data":null}` inside `relationships`.

### Query parameters

Add [`search`](queries-and-representation.md#typed-query-parameter-binding) and the
[author include policy](queries-and-representation.md#include-related-resources).
Restart and refresh the spec. The collection GET now exposes these parameters.

```bash
jq -c '.paths["/articles"].get.parameters |
       (map(.name), (.[] | select(.name == "page[size]").schema))' openapi.json
```

```text
["filter[status]","page[number]","page[size]","fields[articles]","fields[people]","include","sort"]
{"type":"integer","format":"int32","maximum":100,"minimum":1}
```

The page size ranges from 1 to 100, just as in `ArticleQuery`. Springdoc uses the `@BindParam` names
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
`"title": "Working with JSON:API"`. In the refreshed spec, the example lives
on the shared response field.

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
