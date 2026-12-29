---
title: "Resources and PATCH"
description: "Return resource collections and nullable single resources, add top-level metadata and links, and handle partial updates with PatchPresence and @JsonApiPatchTarget."
---

# Read collections, return nullable resources, add top-level metadata, and handle partial updates {#resources-and-patch}

## Resource collections and bodyless responses {#collections-and-bodyless-responses}

Add `GET /articles` to the [first `ArticleController`](getting-started.md#implement-a-first-controller).
Returning a `List<Article>` (or any `Iterable<Article>`) writes a JSON:API collection
(`"data": [...]`, or `"data": []` when empty):

```java
@GetMapping
public List<Article> list() {
    return articleService.findAll();
}
```

To delete an article, add a resource DELETE handler:

```java
import org.springframework.web.bind.annotation.DeleteMapping;

@DeleteMapping("/{id}")
public ResponseEntity<Void> delete(@PathVariable("id") String id) {
    articleService.delete(id);
    return ResponseEntity.noContent().build();
}
```

Unlike a [relationship DELETE](relationships.md#to-many-relationship-linkage), this deletes the
article itself.

Returning `ResponseEntity.noContent().build()` (`204 No Content`) or a plain Java `null` produces a
bodyless HTTP response. This is different from an absent single resource, which keeps an explicit
`"data": null` primary member (see below).

## Nullable single resources (`JsonApiNullableResponse<T>`) {#nullable-single-resources}

Use `JsonApiNullableResponse<T>` when one resource may be absent. It keeps primary `data` present
with an explicit JSON `null`; it is not a bodyless response. A typical related-resource endpoint is:

```java
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiNullableResponse;

@GetMapping("/{id}/author")
public JsonApiNullableResponse<Person> getAuthor(@PathVariable("id") String id) {
    return JsonApiNullableResponse.of(articleService.author(id));
}
```

For an existing article with no author, the response is `200 OK` with:

```json
{"data":null}
```

An article that does not exist is a different application outcome: return `404 Not Found` through
your normal Spring exception handling or a `ResponseEntity`. Do not use `data:null` to mean the
article itself is missing.

The declared `T` is the complete resource type used for mapping and representation policy, even
when the value is `null`. Sparse fieldsets and `include` are validated against that type; an
explicit permitted include produces `"included":[]` when the resource is absent. Do not wrap a
collection: use an ordinary `List<T>` for resource arrays. `JsonApiNullableResponse` exposes the
same optional envelope conveniences as `JsonApiResponse`:

```java
return JsonApiNullableResponse.of(articleService.author(id))
    .withMeta(Meta.of(Map.of("request", "req-7")));
```

| Handler result | Response |
| --- | --- |
| `JsonApiNullableResponse.of(null)` | `200 OK`, `{"data":null}` |
| plain Java `null` | bodyless `200 OK` |
| `ResponseEntity.noContent().build()` | bodyless `204 No Content` |
| `List.of()` | `200 OK`, `{"data":[]}` |
| `new JsonApiToOneRelationship(null)` on a linkage endpoint | `200 OK`, `{"data":null}` |

`JsonApiResponse<T>` remains for non-null resource or collection values. Relationship linkage keeps
its dedicated response contracts; see [Relationship linkage](relationships.md).

!!! note "Reading relationship linkage on `POST` create requests"
    The `ArticleCreateRequest` from [Getting started](getting-started.md#define-the-resource-dtos)
    binds author linkage as a `ResourceIdentifier`, not a loaded `Person`.
    See the [Core Resources guide](https://jsonapi.kazforge.com/core/1.2.0/resources/#write-relationships-read-linkage).

## Typed relationships in resource DTOs {#typed-relationships}

Declare `@JsonApiRelationship ResourceReference.ById<Person, UUID>` on a create DTO to receive
the related person's persistent ID as a `UUID`. On a PATCH DTO, wrap the reference in
`PatchPresence<ResourceReference.ById<Person, UUID>>` to distinguish omission, clearing, and
replacement. The base `ResourceReference<Person, UUID>` also binds to `ById`. Binding never
loads a resource or hydrates it from `included`.

On responses, use `ResourceReference.ofId(id)` for linkage or `ResourceReference.ofResource(person)`
when the resource is already available. Both write linkage, but a selected `include` requires the
materialized form; an identity-only value yields `500 RESPONSE_SERIALIZATION_FAILED`.

Typed references require persistent IDs and reject `lid`. Use `RelationshipLinkage` to retain
identifier `meta`. See [Core's typed resource reference guide](https://jsonapi.kazforge.com/core/1.2.0/resources/#typed-resource-references).
Standalone [relationship-linkage endpoints](relationships.md) still use raw identifiers.

## Top-level metadata and links (`JsonApiResponse<T>`) {#top-level-metadata-and-links}

To add top-level `meta`, `links`, or an explicit `jsonapi` object, wrap the non-null resource or
collection in `JsonApiResponse<T>`, optionally inside a `ResponseEntity`. For an optional single
resource, `JsonApiNullableResponse<T>` exposes the same `withMeta`, `withLinks`, and `withJsonApi`
conveniences, including when its value is `null`. Replace the `list()` method above with this
version for the same `GET /articles` route:

```java
import com.kazforge.jsonapi.core.model.Link;
import com.kazforge.jsonapi.core.model.Links;
import com.kazforge.jsonapi.core.model.Meta;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResponse;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;

@GetMapping
public JsonApiResponse<List<Article>> list() {
    List<Article> articles = articleService.findAll();
    return JsonApiResponse.of(articles)
        .withMeta(Meta.of(Map.of("total", articles.size())))
        .withLinks(Links.ofLinks(Map.of("self", new Link.StringLink("/articles"))));
}
```

This serializes the primary `data` array alongside top-level `"meta": {"total": ...}` and
`"links": {"self": "/articles"}`, while still applying the request's `include` and `fields[TYPE]`
selection.

## Partial updates with ordinary and wrapped attributes {#partial-updates-with-patchpresence}

Use `@Valid @RequestBody ArticleSettings patch` in the controller. For attributes that
clients can set but cannot clear, use reference types such as `Boolean` and `Integer`.
Use ordinary attributes throughout the DTO or add `PatchPresence<T>` for fields that clients
can clear.

```java
@JsonApiResource(type = "articles")
public record ArticleSettings(
    @JsonApiId String id,
    @JsonApiAttribute Boolean featured,
    @JsonApiAttribute Integer priority,
    @JsonApiAttribute PatchPresence<String> title) {}
```

With `"attributes": {"featured": false, "priority": 0}`, the service receives `false`, `0`,
and an omitted title. Leave ordinary attributes unchanged when their Java value is `null`.
Sending `"featured": null` fails before validation with HTTP 400 and
`source.pointer` set to `/data/attributes/featured`. Unwrapped primitives cannot represent omission.
Choose constraints and validation groups that allow omission where appropriate.

Plain nested objects, collections and maps are whole replacements. Core binds a nested object
recursively when it directly declares a presence wrapper. The same rules then apply to each
member. Relationships and meta still require wrappers.

### Using `PatchPresence<T>` for every change

The following `ArticlePatch` example wraps both the title and author. The resource ID stays unwrapped.

```java
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiRelationship;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.patch.PatchPresence;
import jakarta.validation.constraints.NotBlank;

@JsonApiResource(type = "articles")
public record ArticlePatch(
    @JsonApiId String id,
    @JsonApiAttribute PatchPresence<@NotBlank String> title,
    @JsonApiRelationship PatchPresence<ResourceIdentifier> author) {}
```

Each `PatchPresence<T>` component binds to one of three states:

| Request JSON member | Bound `PatchPresence<T>` state | Meaning |
| --- | --- | --- |
| Omitted from JSON | `PatchPresence.Omitted` | Keep the existing value |
| Explicit JSON `null` | `PatchPresence.Present` with `value() == null` | Clear the value (or reject if required, such as `@NotBlank` on `title`) |
| Supplied JSON value | `PatchPresence.Present` with converted `value()` | Replace with the supplied value |

See the [Core PATCH guide](https://jsonapi.kazforge.com/core/1.2.0/patches/) for nested structured
attributes, container replacement rules, and to-many relationship linkage updates.

### Using your own presence wrapper

With Core's Jackson 3 runtime, you can use an application-defined wrapper alongside ordinary
attributes and `PatchPresence<T>`. For example, declare a title as `@JsonApiAttribute Field<String> title`
using this record.

```java
import com.kazforge.jsonapi.annotation.JsonApiPatchPresence;

@JsonApiPatchPresence
public record Field<T>(
    @JsonApiPatchPresence.Flag boolean supplied,
    @JsonApiPatchPresence.Value T value) {}
```

Omitting `title` gives `Field(false, null)`. Sending `"title": null` gives `Field(true, null)`,
and `"title": "Updated"` gives `Field(true, "Updated")`. For constraints such as
`Field<@NotBlank String>`, register a Jakarta Validation `ValueExtractor` for your wrapper
that skips omissions and emits supplied values, including null. See
[Core's wrapper requirements](https://jsonapi.kazforge.com/core/1.2.0/patches/#use-your-own-presence-wrapper).

### Input-only and read-only members {#input-only-and-read-only-members}

A typed PATCH DTO binds through Jackson's deserialization model, so a member needs a deserialization
target rather than a readable accessor. Setter-only, creator-only, and
`@JsonProperty(access = WRITE_ONLY)` members bind like any other attribute, plain or wrapped in
`PatchPresence<T>`.

A member with no deserialization target, such as a getter-only or
`@JsonProperty(access = READ_ONLY)` declaration, stays valid while the request omits it. Supplying
it fails with `400 Bad Request`, code `NON_DESERIALIZABLE_PROPERTY`, and `source.pointer` at the
attribute.

## Declare trusted route identity (`@JsonApiPatchTarget`) {#declare-trusted-route-identity}

JSON:API requires a `PATCH` request's `data.type` and `data.id` to match the endpoint URL. Never
trust the request body alone to decide which persisted record to modify.

Annotate the `@PatchMapping` method with `@JsonApiPatchTarget("<type>")`
(`com.kazforge.jsonapi.spring.webmvc.JsonApiPatchTarget`). The body must match the declared type
and the original `{id}` route value exactly. Even on a handler that takes `@PathVariable UUID`,
UUID spellings that differ only in case still conflict as JSON:API IDs.

```java
import com.kazforge.jsonapi.spring.webmvc.JsonApiPatchTarget;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;

// Inside @RestController @RequestMapping("/articles") @JsonApiEndpoint ArticleController:
@PatchMapping("/{id}")
@JsonApiPatchTarget("articles")
public Article update(@Valid @RequestBody ArticlePatch patch) {
    return articleService.update(patch.id(), patch.title(), patch.author());
}
```

`@JsonApiPatchTarget` validates the body ID against the matched route before binding, so
`patch.id()` can be used directly. The controller or method must still be opted in with
`@JsonApiEndpoint`.

Inside your application service, pattern-match on `PatchPresence` to apply only the supplied changes:

```java
// Illustrative application service logic
Article current = findById(id);

String nextTitle = switch (titlePatch) {
    case PatchPresence.Omitted<String> ignored -> current.title();
    case PatchPresence.Present<String>(var value) -> value;
};

Person nextAuthor = switch (authorPatch) {
    case PatchPresence.Omitted<ResourceIdentifier> ignored -> current.author();
    case PatchPresence.Present<ResourceIdentifier>(var identifier) ->
        identifier == null ? null : findPerson(identifier);
};
```

Send a partial update that changes `title` and omits `author`:

```http
PATCH /articles/42
Content-Type: application/vnd.api+json
Accept: application/vnd.api+json

{"data":{"type":"articles","id":"42","attributes":{"title":"Revised JSON:API guide"}}}
```

Here `patch.title()` is `Present("Revised JSON:API guide")` and `patch.author()` is `Omitted`, so
the existing author (`Ada`) is preserved. A PATCH handler may return the updated `Article`
(`200 OK`) or `ResponseEntity<Void>` (`204 No Content`).

Automatic protocol and validation checks on `PATCH`:

- **Route identity mismatch (`409 Conflict`):** If the request body's `data.type` is not
  `"articles"` or `data.id` does not match the URL's `{id}` (`"42"`), document validation fails
  before DTO binding with code `ENDPOINT_IDENTITY_MISMATCH`.
- **Unknown PATCH members (`400 Bad Request`):** Supplying an attribute or relationship not declared
  on `ArticlePatch` fails with code `UNKNOWN_PATCH_MEMBER`.
- **Presence-aware `@Valid` checks (`400 Bad Request`):** With `PatchPresenceValueExtractor`
  registered (automatic in Spring Boot; configured on `LocalValidatorFactoryBean` in standalone
  WebMVC), omitting `title` passes validation, whereas sending `"title": null` or `"title": " "`
  fails `@NotBlank` with `INVALID_FIELD` and `source.pointer: "/data/attributes/title"`.

### Custom route variable names (`idVariable`) {#custom-route-variable-names}

By default, `@JsonApiPatchTarget` reads the `"id"` URI template variable (`idVariable = "id"`). When
a route uses a different variable name—such as a nested route where `{id}` identifies a parent
resource—specify `idVariable` explicitly. This example belongs in a controller without the
class-level `/articles` prefix:

```java
@PatchMapping("/groups/{id}/articles/{articleId}")
@JsonApiPatchTarget(value = "articles", idVariable = "articleId")
public ResponseEntity<Void> updateGroupArticle(@Valid @RequestBody ArticlePatch patch) {
    articleService.update(patch.id(), patch.title(), patch.author());
    return ResponseEntity.noContent().build();
}
```

### Programmatic route identity callback {#programmatic-route-identity-callback}

For centralized route identity, use a [converter callback](configuration.md#custom-converter-and-programmatic-patch-identity).
It takes precedence over `@JsonApiPatchTarget`. A resource PATCH endpoint with no resolvable
identity fails with `500` before the adapter reads the request body.

## Low-level `PatchCommand<T>` binding {#low-level-patch-commands}

To inspect changes without defining a PATCH DTO, replace the `update(ArticlePatch)` handler
for `PATCH /articles/{id}` with this `PatchCommand<Article>` version:

```java
import com.kazforge.jsonapi.patch.PatchCommand;

@PatchMapping("/{id}")
@JsonApiPatchTarget("articles")
public ResponseEntity<Void> updateWithCommand(@RequestBody PatchCommand<Article> command) {
    articleService.applyChanges(command.identity(), command.changes());
    return ResponseEntity.noContent().build();
}
```

The resource type argument (`Article`) must be a single concrete `@JsonApiResource` class; raw
`PatchCommand`, wildcards, unresolved type variables, and collection targets fail as configuration
errors. See the [Core PATCH guide](https://jsonapi.kazforge.com/core/1.2.0/patches/#low-level-commands)
for inspecting `PatchChange` entries.

**Next:** [Bind query parameters and include related resources](queries-and-representation.md).
