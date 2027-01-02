---
title: "Queries and representation"
description: "Bind typed filter and pagination DTOs with @JsonApiQueryParams, configure IncludePolicy for compound documents, and apply sparse fieldsets."
---

# Find articles and choose the response fields {#queries-and-representation}

This request fetches the second page of published articles, sorted by title from Z to A.
The minus sign in `sort=-title` sets the descending order.

```http
GET /articles?filter%5Bstatus%5D=PUBLISHED&page%5Bnumber%5D=2&page%5Bsize%5D=20&sort=-title
Accept: application/vnd.api+json
```

The URL encodes `[` and `]` as `%5B` and `%5D`. The adapter parses the query string. Your service chooses which articles match.
To [include Ada’s name](#include-related-resources), you can also tell Core which
related resources the client may request.

## Bind the query to a record {#typed-query-parameter-binding}

Replace the [collection handler](resources-and-patch.md#collections-and-bodyless-responses)
with `search`. Use `@BindParam` for the exact names in the URL. The resolver ignores
form and body parameters.

### Filtering, numbered pagination, and sort {#filtering-numbered-pagination-and-sort}

```java
import com.kazforge.jsonapi.query.JsonApiQuery;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiQueryParams;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.BindParam;
import org.springframework.web.bind.annotation.GetMapping;

public enum Status { DRAFT, PUBLISHED }

public record ArticleQuery(
    @BindParam("filter[status]") @Nullable Status status,
    @BindParam("page[number]") @Min(1) @Nullable Integer number,
    @BindParam("page[size]") @Min(1) @Max(100) @Nullable Integer size,
    JsonApiQuery requested) {}

// Inside @RestController @RequestMapping("/articles") @JsonApiEndpoint ArticleController:
@GetMapping
public List<Article> search(@Valid @JsonApiQueryParams ArticleQuery query) {
    return articleService.search(query);
}
```

For the request above, `query.status()` is `Status.PUBLISHED`, `query.number()` is `2`
and `query.size()` is `20`. The optional `JsonApiQuery` component gives you the rest.

- `query.requested().sort()` contains one entry, `SortField.descending("title")`.
- `query.requested().selection()` gives you the requested `includePaths()` and `fieldsets()`.

Choose defaults in your service (for example, page 1 and size 20). Map allowed sort fields
to your database query and use a stable tie-breaker. If you use Spring Data, convert the
query to a `Pageable` in your service. Replace the `search` handler above to return pagination
metadata and links:

```java
import com.kazforge.jsonapi.core.model.Links;
import com.kazforge.jsonapi.core.model.Meta;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResponse;
import java.util.Map;
import org.springframework.data.domain.Page;

@GetMapping
public JsonApiResponse<List<Article>> search(@Valid @JsonApiQueryParams ArticleQuery query) {
    Page<Article> page = articleService.searchPage(query);
    return JsonApiResponse.of(page.getContent())
        .withMeta(Meta.of(Map.of("total", page.getTotalElements())))
        .withLinks(Links.ofLinks(paginationLinks(query, page)));
}
```

Here `searchPage` returns a page of resource DTOs. Your `paginationLinks` helper builds
the link map and preserves other query parameters.

### Cursor pagination and repeated parameters {#cursor-pagination-and-repeated-parameters}

Add a separate `GET /articles/feed` handler for cursor pagination. Here `List<Status>` accepts
several `filter[status]` values, while `page[after]` accepts a single opaque cursor:

```java
public record ArticleFeedQuery(
    @BindParam("filter[status]") List<Status> statuses,
    @BindParam("page[after]") @Nullable String after) {}

@GetMapping("/feed")
public List<Article> feed(@Valid @JsonApiQueryParams ArticleFeedQuery query) {
    return articleService.feed(query);
}
```

```http
GET /articles/feed?filter%5Bstatus%5D=DRAFT&filter%5Bstatus%5D=PUBLISHED&page%5Bafter%5D=art-42
Accept: application/vnd.api+json
```

`query.statuses()` receives `List.of(Status.DRAFT, Status.PUBLISHED)` in request order, and
`query.after()` receives `"art-42"`. Lists retain duplicates; a single value is not split on commas.

### Constructor and conversion rules {#constructor-and-conversion-rules}

Use a record or a class with one public constructor. The resolver calls the canonical
record constructor or the class constructor. Dots and brackets in `@BindParam` are
literal characters. The resolver never follows nested paths or calls setters.

| Constructor argument | How to declare it |
| --- | --- |
| One filter, page value or custom parameter | Use `@BindParam` and a simple reference type that MVC's `ConversionService` can convert, such as `String`, `Integer`, `Long`, `Boolean`, `UUID` or an enum. Primitives and `Class` are unsupported. |
| Repeated key | Use `@BindParam` and `List<T>` with a concrete simple element type. |
| `include`, `sort`, `fields` or `fields[TYPE]` | Read these from one optional, unannotated `JsonApiQuery` argument. These names are reserved and cannot use `@BindParam`. |

A missing scalar becomes `null` and a missing list becomes `List.of()`.
Sending `page[after]=` supplies the empty string. For other types the conversion
must produce a non-null value.

Repeating a scalar, sending an undeclared parameter or supplying an invalid value
returns [400 Bad Request](validation-and-errors.md#default-protocol-error-reference).

When an endpoint needs custom query binding rules, accept `JsonApiRequestContext` directly as a
handler parameter (see [Configuration](configuration.md#inspecting-request-context-directly)).

## Include related resources {#include-related-resources}

By default, Core uses `IncludePolicy.denyAll()`. An article can link to its author by type and ID,
but a request for `include=author` fails until you allow that relationship.

Add this bean to your [Spring configuration](getting-started.md#configure-the-application)
to allow clients to include an article's author:

```java
import com.kazforge.jsonapi.representation.IncludePolicy;
import com.kazforge.jsonapi.representation.RelationshipAllowance;
import com.kazforge.jsonapi.representation.RepresentationPolicy;
import java.util.Set;
import org.springframework.context.annotation.Bean;

@Bean
public static RepresentationPolicy representationPolicy() {
    return RepresentationPolicy.defaults()
        .withIncludePolicy(IncludePolicy.allowing(Set.of(
            RelationshipAllowance.of("articles", "author"))));
}
```

**Spring Boot** applies the bean when it builds the default `JsonApi` runtime.

**Standalone WebMVC** can inject the same bean into the runtime factory. Use this runtime for
both the request-context interceptor and the resource converter.

```java
@Bean
public static JsonApi jsonApi(RepresentationPolicy policy) {
    return JsonApiJackson3.builder(JsonMapper.builder().build())
        .representationPolicy(policy)
        .build();
}
```

With the policy in place, request the article title, its author linkage, and the author resource:

```sh
curl -H 'Accept: application/vnd.api+json' \
  'http://localhost:8080/articles?include=author&fields%5Barticles%5D=title,author'
```

The `search` handler above can read the selection from `query.requested().selection()`.
Your service decides which articles the caller may see and loads the author data it can disclose.
Suppose only [the original article](getting-started.md#implement-a-first-controller) matches.

Spring passes the request's `RepresentationSelection` and the returned articles to Core.
Core applies `fields[articles]=title,author` to each article and writes the author requested
by `include=author` in the top-level `included` array:

```json
{
  "data": [{
    "type": "articles",
    "id": "42",
    "attributes": {"title": "Working with JSON:API"},
    "relationships": {"author": {"data": {"type": "people", "id": "7"}}}
  }],
  "included": [{
    "type": "people",
    "id": "7",
    "attributes": {"name": "Ada"}
  }]
}
```

Try changing `fields[articles]=title,author` to `fields[articles]=title`.
The article loses its author linkage, but `include=author` still puts Ada in
`included`. Your service chooses the database projection independently.

See JSON:API 1.1 on
[including related resources](https://jsonapi.org/format/1.1/#fetching-includes) and
[sparse fieldsets](https://jsonapi.org/format/1.1/#fetching-sparse-fieldsets), and Core's
[query guide](https://jsonapi.kazforge.com/core/1.3.1/query-and-representation/) and
[representation policy options](https://jsonapi.kazforge.com/core/1.3.1/configuration/#representation-policy).

## Read-time vs. write-time `include` errors {#read-time-vs-write-time-include-errors}

On a resource `GET` or `HEAD`, an unknown, denied, or over-depth include path produces HTTP 400
with `DISALLOWED_INCLUDE_PATH` and `source.parameter` set to `include`.

On a typed resource `POST` or `PATCH`, Spring checks the selection against the declared response
resource type before binding arguments or calling the handler. An unknown path gives
`INVALID_INCLUDE_PATH`; a denied one gives `DENIED_RELATIONSHIP_INCLUDE`. Both return HTTP 400
and identify `include`. An invalid or denied field identifies the decoded parameter, such as
`fields[articles]`. See [representation selection on mutations](validation-and-errors.md#representation-selection-on-mutations)
for supported return types, bodyless responses, and handlers that manage their own selection.

A permitted path can still fail when Core writes the response. If the handler returns only an
identity reference for the requested author, Core cannot write the included person. The response
is HTTP 500 with `RESPONSE_SERIALIZATION_FAILED`, and a mutation may already have succeeded.

On a relationship GET, the converter checks `include` when it writes the linkage document.
A `204 No Content` response skips this check. For POST, PATCH and DELETE, see
[how linkage handlers check `include`](relationships.md#linkage-validation-and-include-behavior).

[See how validation errors point to a field or query parameter](validation-and-errors.md).
