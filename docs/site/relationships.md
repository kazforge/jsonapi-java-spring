---
title: "Relationship linkage"
description: "Distinguish nullable related-resource responses from JSON:API to-one and to-many relationship-linkage endpoints with PrimaryDataContext.RELATIONSHIP."
---

# Change an author or manage reviewers {#relationship-linkage}

Do you need Ada’s name, or just her ID? Pick the URL by what you want in `data`.

## Choose the endpoint {#endpoint-roles}

| Request | What the client receives | Endpoint role |
| --- | --- | --- |
| `GET /articles/42` | The article with Ada's ID under `relationships.author.data` | `RESOURCE` |
| `GET /articles/42/author` | Ada's person record, including her name | `RESOURCE` |
| `GET /articles/42/relationships/author` | Just `{"type":"people","id":"7"}` | `RELATIONSHIP` |

## What if there is no author? {#nullable-related-resources}

Both author URLs can return `{"data":null}`. For the person record, use
[the optional author handler](resources-and-patch.md#nullable-single-resources)
with the default `RESOURCE` role. For the identifier (the *linkage*), switch
to `RELATIONSHIP`. The adapter then uses `JsonApiRelationshipHttpMessageConverter`
in place of `JsonApiResourceHttpMessageConverter`.

## Replace or clear the author {#to-one-relationship-linkage}

Use `JsonApiToOneRelationship` for the PATCH body and for a GET that can return
`{"data":null}`. If every article has an author, the GET can return
`ResourceIdentifier` directly.

```java
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiToOneRelationship;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/articles/{id}/relationships/author")
@JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
public class AuthorRelationshipController {
    private final ArticleService articleService;

    public AuthorRelationshipController(ArticleService articleService) {
        this.articleService = articleService;
    }

    @GetMapping
    public JsonApiToOneRelationship get(@PathVariable("id") String id) {
        return new JsonApiToOneRelationship(articleService.getAuthorIdentifier(id));
    }

    @PatchMapping
    public ResponseEntity<Void> replace(
            @PathVariable("id") String id,
            @RequestBody JsonApiToOneRelationship author) {
        articleService.setAuthorIdentifier(id, author.identifier());
        return ResponseEntity.noContent().build();
    }
}
```

To assign Ada, send her ID. The URL identifies the article and the body identifies
the person. [`@JsonApiPatchTarget`](resources-and-patch.md#declare-trusted-route-identity)
applies only to resource PATCH requests and has no effect here.

```http
PATCH /articles/42/relationships/author
Content-Type: application/vnd.api+json

{"data":{"type":"people","id":"7"}}
```

To clear the author, send `{"data":null}`. The wrapper is present and `author.identifier()` is
`null`; an empty HTTP body instead fails with `400 Bad Request`. On `GET`,
`new JsonApiToOneRelationship(null)` writes `{"data":null}`, while Java `null` returns no body.

## Add and remove reviewers {#to-many-relationship-linkage}

Use `List<ResourceIdentifier>` for both `GET` responses and `PATCH`, `POST`, and `DELETE` request
bodies. The HTTP method determines the operation:

| HTTP method | JSON:API operation |
| --- | --- |
| `GET` | Read current linkage (`{"data":[...]}` or `{"data":[]}`) |
| `PATCH` | Replace all linkage (`{"data":[]}` clears the relationship) |
| `POST` | Add the supplied identifiers to the relationship |
| `DELETE` | Remove the supplied identifiers from the relationship (without deleting the related resources) |

```java
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/articles/{id}/relationships/reviewers")
@JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
public class ReviewersRelationshipController {
    private final ArticleService articleService;

    public ReviewersRelationshipController(ArticleService articleService) {
        this.articleService = articleService;
    }

    @GetMapping
    public List<ResourceIdentifier> get(@PathVariable("id") String id) {
        return articleService.getReviewerIdentifiers(id);
    }

    @PatchMapping
    public ResponseEntity<Void> replace(
            @PathVariable("id") String id,
            @RequestBody List<ResourceIdentifier> reviewers) {
        articleService.setReviewerIdentifiers(id, reviewers);
        return ResponseEntity.noContent().build();
    }

    @PostMapping
    public ResponseEntity<Void> add(
            @PathVariable("id") String id,
            @RequestBody List<ResourceIdentifier> reviewers) {
        articleService.addReviewerIdentifiers(id, reviewers);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> remove(
            @PathVariable("id") String id,
            @RequestBody List<ResourceIdentifier> reviewers) {
        articleService.removeReviewerIdentifiers(id, reviewers);
        return ResponseEntity.noContent().build();
    }
}
```

```http
POST /articles/42/relationships/reviewers
Content-Type: application/vnd.api+json

{"data":[{"type":"people","id":"9"}]}
```

An empty to-many `GET` returns `200 OK` with `{"data":[]}`. Mutation handlers may return a bodyless
`204 No Content` (`ResponseEntity<Void>`) or `200 OK` with the updated linkage.

## Validation and `include` behavior on linkage endpoints {#linkage-validation-and-include-behavior}

Core preserves `id`, supported `lid` values and each identifier's `meta`.
If a request fails, check the following.

| HTTP status | What to check |
| --- | --- |
| 400 | Supply `data` with a valid identifier or null for one author, or an array of distinct identifiers for reviewers. Leave `attributes`, `relationships` and `links` off the identifiers. |
| 400 | For the linkage handlers above, omit `include` or send `include=`. On POST, PATCH or DELETE, a nonempty `include` triggers `DISALLOWED_INCLUDE_PATH` with `source.parameter` set to `include` before the handler runs, even with an optional body or a 204 response. |
| 500 | Check the handler signature. The adapter rejects PUT, raw `List`, POST or DELETE with `JsonApiToOneRelationship`, and PATCH with `@RequestBody ResourceIdentifier`. |

For example, a `void` handler that writes directly to `HttpServletResponse` and binds
no linkage request body can decide which includes to allow.

## Return linkage with links and metadata

For top-level `links`, `meta`, or `included` resources, write a Core `JsonApiDocument` with
[`JsonApiDocumentResponseWriter`](configuration.md#advanced-document-responses). To return
`links.related` alongside `links.self`, pass the relationship context explicitly. Without it,
Core applies resource rules and rejects `links.related`.

```java
import com.kazforge.jsonapi.core.aggregate.ValidationContext;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;

var context = ValidationContext.defaults()
    .withPrimaryDataContext(PrimaryDataContext.RELATIONSHIP);
writer.write(document, context, 200, response);
```

To show Ada’s name alongside each article, [include the author in a collection](queries-and-representation.md#include-related-resources).
