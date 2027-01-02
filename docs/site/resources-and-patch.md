---
title: "Resources and PATCH"
description: "Return resource collections and nullable single resources, add top-level metadata and links, and handle partial updates with PatchPresence and @JsonApiPatchTarget."
---

# Update an article and return resources {#resources-and-patch}

An editor changes the title of [article 42](getting-started.md#create-an-article).
To keep Ada as the author, leave `author` out of the PATCH request.

```http
PATCH /articles/42
Content-Type: application/vnd.api+json
Accept: application/vnd.api+json

{"data":{"type":"articles","id":"42","attributes":{"title":"Revised JSON:API guide"}}}
```

## Read only the changes {#partial-updates-with-patchpresence}

Use a separate record for the fields an editor may change. The title must stay
nonblank, while the article can lose its author.

### Using `PatchPresence<T>` for every change

Wrap each editable field in `PatchPresence` to tell what the client sent.
Keep the ID on the record so the service can use it after the route check.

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

For this request, `patch.title()` is `Present("Revised JSON:API guide")` and
`patch.author()` is `Omitted`. Compare the three ways to send the author.

| Inside `data.relationships` | `patch.author()` | Service action |
| --- | --- | --- |
| No `author` member | `PatchPresence.Omitted` | Keep Ada |
| `"author":{"data":null}` | `PatchPresence.Present` with a null value | Clear the author |
| `"author":{"data":{"type":"people","id":"9"}}` | `PatchPresence.Present` with a `ResourceIdentifier` | Look up person 9 and assign them |

## Check the article ID against the URL {#declare-trusted-route-identity}

Add this method to the [controller](getting-started.md#create-an-article).
The PATCH DTO can be the only argument. Keep `@JsonApiPatchTarget` on the method
so the adapter checks the body against the route before binding it.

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

The adapter compares `data.type` with `articles` and `data.id` with the original
`{id}` path value. Even two UUID spellings that differ only in case conflict.
A mismatch returns `409 ENDPOINT_IDENTITY_MISMATCH`. Once the check passes,
you can use `patch.id()` directly. Your service still checks access to the article.

Inside `ArticleService.update`, use the current value for each omitted field.
Here the method parameters are `id`, `titlePatch` and `authorPatch`.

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

Return the updated article for `200 OK`, or use `ResponseEntity<Void>` for
`204 No Content`. With `@Valid`, the editor can omit the title. A null or blank
title produces a [field error](validation-and-errors.md#default-validation-error-responses).

Unknown members fail with `400 UNKNOWN_PATCH_MEMBER`. For a read-only member,
the [error response](validation-and-errors.md#default-protocol-error-reference)
points to the supplied value. For example, trying to clear a read-only author
produces `NON_DESERIALIZABLE_PROPERTY` at `/data/relationships/author/data`.

### Custom route variable names (`idVariable`) {#custom-route-variable-names}

By default, `@JsonApiPatchTarget` reads `{id}`. Here that variable identifies
the group, so point `idVariable` at `{articleId}`. Use a controller marked with
`@JsonApiEndpoint` without the class-level `/articles` prefix.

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

## When an ordinary attribute is enough

If clients can set a field but never clear it, use a reference type such as
`Boolean` or `Integer`. You can use ordinary attributes throughout a PATCH record
or mix them with wrapped fields. For example, suppose you add two article settings.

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

See [Core's PATCH guide](https://jsonapi.kazforge.com/core/1.3.1/patches/)
for nested attributes, containers and to-many updates.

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
[Core's wrapper requirements](https://jsonapi.kazforge.com/core/1.3.1/patches/#use-your-own-presence-wrapper).

## Typed relationships in resource DTOs {#typed-relationships}

The [create record](getting-started.md#create-an-article) receives a
[`ResourceIdentifier`](https://jsonapi.kazforge.com/core/1.3.1/resources/#write-relationships-read-linkage).
If you change `Person.id` to `UUID`, use `@JsonApiRelationship ResourceReference.ById<Person, UUID>`
to get the converted ID. On a PATCH DTO, wrap the reference in
`PatchPresence<ResourceReference.ById<Person, UUID>>` to distinguish omission, clearing, and
replacement. The base `ResourceReference<Person, UUID>` also binds to `ById`. Binding never
loads a resource or hydrates it from `included`.

On responses, use `ResourceReference.ofId(id)` for linkage or `ResourceReference.ofResource(person)`
when the resource is already available. Both write linkage. To [include the person](queries-and-representation.md#read-time-vs-write-time-include-errors), supply the resource.

Typed references require persistent IDs and reject `lid`. Use `RelationshipLinkage` to retain
identifier `meta`. See [Core's typed resource reference guide](https://jsonapi.kazforge.com/core/1.3.1/resources/#typed-resource-references).
Standalone [relationship-linkage endpoints](relationships.md) still use raw identifiers.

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

The `@NotBlank` constraint on `ArticlePatch` no longer runs. If the client supplies a title,
`applyChanges` must reject null or blank values before updating the article.

The resource type argument (`Article`) must be a single concrete `@JsonApiResource` class; raw
`PatchCommand`, wildcards, unresolved type variables, and collection targets fail as configuration
errors. See the [Core PATCH guide](https://jsonapi.kazforge.com/core/1.3.1/patches/#low-level-commands)
for inspecting `PatchChange` entries.

## List and delete articles {#collections-and-bodyless-responses}

Add `GET /articles` to [`ArticleController`](getting-started.md#create-an-article).
A `List<Article>` or any other `Iterable<Article>` gives the client an array in
`data`, even when the list is empty.

```java
import java.util.List;

@GetMapping
public List<Article> list() {
    return articleService.findAll();
}
```

To delete the article itself, add a DELETE handler.

```java
import org.springframework.web.bind.annotation.DeleteMapping;

@DeleteMapping("/{id}")
public ResponseEntity<Void> delete(@PathVariable("id") String id) {
    articleService.delete(id);
    return ResponseEntity.noContent().build();
}
```

To remove just a reviewer, [delete the relationship](relationships.md#to-many-relationship-linkage).

## Nullable single resources (`JsonApiNullableResponse<T>`) {#nullable-single-resources}

To read the author independently, add this method to `ArticleController`.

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

If the article itself is missing, return `404 Not Found` through
[Spring exception handling](validation-and-errors.md#application-and-domain-errors)
or a `ResponseEntity`.

Even when the author is absent, Core checks sparse fieldsets and includes against
`Person`. A permitted explicit include then produces `"included":[]`.
Use a list for collections. The return type tells Spring which response to write.

| Handler result | Response |
| --- | --- |
| `JsonApiNullableResponse.of(null)` | `200 OK`, `{"data":null}` |
| plain Java `null` | bodyless `200 OK` |
| `ResponseEntity.noContent().build()` | bodyless `204 No Content` |
| `List.of()` | `200 OK`, `{"data":[]}` |
| `new JsonApiToOneRelationship(null)` on a linkage endpoint | `200 OK`, `{"data":null}` |

## Add a count and a self link {#top-level-metadata-and-links}

Replace the `list()` method with this version to return the count alongside the articles.
Use `JsonApiResponse<T>` for a collection or one non-null resource. You can still
wrap it in `ResponseEntity` to set the HTTP status and headers.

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

For a collection containing one article, the client gets `"meta": {"total": 1}` and
`"links": {"self": "/articles"}` alongside the `data` array. Core still applies
the request's `include` and `fields[TYPE]` selection.

Both `JsonApiResponse` and `JsonApiNullableResponse` support `withMeta`, `withLinks`
and `withJsonApi` for an explicit `jsonapi` object. For example, attach a request ID
even if the author is absent.

```java
return JsonApiNullableResponse.of(articleService.author(id))
    .withMeta(Meta.of(Map.of("request", "req-7")));
```

[Change the author or add reviewers](relationships.md) without sending the article itself.
