---
title: "OpenAPI with Springdoc"
description: "Generate OpenAPI 3.1 schemas for JSON:API endpoints in Spring Boot MVC."
---

# OpenAPI with Springdoc {#springdoc}

Add `jsonapi-java-springdoc` at the same version as the
[Boot starter](getting-started.md#configure-the-application). The module includes Springdoc's
WebMVC API. Keep Boot's BOM for dependency management.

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

To explore the API in Swagger UI, add these dependencies too. This example uses
Boot 4.2.1 and Springdoc 3.3.1, with the same version for the API and UI.

=== "Gradle Kotlin DSL"

    ```kotlin
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.3.1")
    runtimeOnly("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1")
    ```

=== "Maven"

    ```xml
    <dependency>
        <groupId>org.springdoc</groupId>
        <artifactId>springdoc-openapi-starter-webmvc-api</artifactId>
        <version>3.3.1</version>
    </dependency>
    <dependency>
        <groupId>org.springdoc</groupId>
        <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
        <version>3.3.1</version>
        <scope>runtime</scope>
    </dependency>
    ```

Run the [article controller](getting-started.md#create-an-article) with the
`GET /articles/{id}` handler. Open
[Swagger UI](http://localhost:8080/swagger-ui/index.html), expand that GET and
find **Responses → 200 → Example Value**. Look under `data.attributes` for the
title and `data.relationships.author.data` for the author's identifier.
Switch to **Schema** to see the types behind the example.

## Generated schemas {#operation-schemas}

Save the [OpenAPI 3.1 document](http://localhost:8080/v3/api-docs) so you can
inspect it with `jq`. The excerpts below show one selected value per line.

```bash
curl -fsS http://localhost:8080/v3/api-docs -o openapi.json
```

### Follow the article from the response to the title

Start at the JSON:API media type for the 200 response. Follow the document's
`data` reference to the reusable article schema.

```bash
jq -c '.paths["/articles/{id}"].get.responses["200"].content["application/vnd.api+json"].schema,
       .components.schemas["JsonApi.Article.ResponseDocument"].properties.data' openapi.json
```

```text
{"$ref":"#/components/schemas/JsonApi.Article.ResponseDocument"}
{"$ref":"#/components/schemas/JsonApi.Article.ResponseResource"}
```

The article contains the title. Its author linkage identifies a person or
holds null when the article has no author.

```bash
jq -c '.components.schemas["JsonApi.Article.ResponseResource"].properties |
       .attributes, .relationships.properties.author.properties.data' openapi.json
```

```text
{"type":"object","properties":{"title":{"type":"string"}}}
{"type":["object","null"],"additionalProperties":false,"properties":{"type":{"type":"string","enum":["people"]},"id":{"type":"string"}},"required":["id","type"]}
```

### Query parameters

With [`search`](queries-and-representation.md#typed-query-parameter-binding) and the
[author include policy](queries-and-representation.md#include-related-resources)
in place, inspect the collection GET. Restart and refresh `openapi.json` after
each code change.

```bash
jq -c '.paths["/articles"].get.parameters[] |
       select(.name == "page[size]" or .name == "fields[articles]" or .name == "include")' openapi.json
```

```text
{"name":"page[size]","in":"query","schema":{"type":"integer","format":"int32","maximum":100,"minimum":1}}
{"name":"fields[articles]","in":"query","style":"form","explode":false,"schema":{"type":"array","items":{"type":"string"}}}
{"name":"include","in":"query","style":"form","explode":false,"schema":{"type":"array","items":{"type":"string"}}}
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

### Check what PATCH accepts

Inspect the [article PATCH handler](resources-and-patch.md#declare-trusted-route-identity)
before trying it in Swagger UI.

```bash
jq -c '.paths["/articles/{id}"].patch.requestBody.content' openapi.json
```

```text
{"application/json":{"schema":{"$ref":"#/components/schemas/ArticlePatch"}}}
```

With the guide's raw `ResourceIdentifier` for `author`, Springdoc falls back to
the Java request schema for both `ArticlePatch` and `ArticleCreateRequest`.
MVC still expects `application/vnd.api+json`. The `application/json` example
in Swagger UI won't work for those requests.

For an author identified by a persistent person ID, try the
[typed reference](resources-and-patch.md#typed-relationships) variant.
Keep `Person.id` as a string and change the author component in `ArticlePatch`.
In the service, replace `ResourceIdentifier` with `ById<Person, String>` in the
`authorPatch` parameter and both switch cases. Look up the person by `identifier.id()`
when the identifier is present.

```java
import com.kazforge.jsonapi.mapping.ResourceReference.ById;

@JsonApiResource(type = "articles")
public record ArticlePatch(
    @JsonApiId String id,
    @JsonApiAttribute PatchPresence<@NotBlank String> title,
    @JsonApiRelationship PatchPresence<ById<Person, String>> author) {}
```

Restart and download the spec again. The PATCH schema now describes a JSON:API
document. Check the required resource fields, the title constraints and the
allowed types for the author's `data`.

```bash
jq -c '.paths["/articles/{id}"].patch.requestBody.content,
       (.components.schemas["JsonApi.ArticlePatch.Patch.Group-DefaultResource"] |
        .required, .properties.attributes,
        .properties.relationships.properties.author.properties.data.type)' openapi.json
```

```text
{"application/vnd.api+json":{"schema":{"$ref":"#/components/schemas/JsonApi.ArticlePatch.Patch.Group-DefaultDocument"}}}
["id","type"]
{"type":"object","additionalProperties":false,"properties":{"title":{"type":"string","allOf":[{"pattern":"[^\\t-\\r ]"}],"minLength":1}}}
["object","null"]
```

Only `id` and `type` are required on the resource. You can omit the title,
but a supplied title must be a nonblank string. To clear the author, send
`"author":{"data":null}` inside `relationships`. Use the same article ID in
the path and body.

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
