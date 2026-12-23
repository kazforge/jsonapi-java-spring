---
title: "Queries and representation"
description: "Bind typed filter and pagination DTOs with @JsonApiQueryParams, configure IncludePolicy for compound documents, and apply sparse fieldsets."
---

# Bind typed query parameters and configure compound documents {#queries-and-representation}

## Typed query parameter binding (`@JsonApiQueryParams`) {#typed-query-parameter-binding}

On an `@JsonApiEndpoint` handler, use `@JsonApiQueryParams` to bind the URL query string to a
record or single-public-constructor class. Form and body parameters are excluded. Use Spring's
`@BindParam` for exact parameter names, including brackets, and `@Valid` to validate the result.

### Filtering, numbered pagination, and sort {#filtering-numbered-pagination-and-sort}

Replace the [`GET /articles` collection handler](resources-and-patch.md#collections-and-bodyless-responses)
with `search` below to accept filters and page numbers on that same route.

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

For this request:

```http
GET /articles?filter[status]=PUBLISHED&page[number]=2&page[size]=20&sort=-title
Accept: application/vnd.api+json
```

- `query.status()` binds to `Status.PUBLISHED`, `query.number()` to `2`, and `query.size()` to `20`.
- The optional, unannotated `JsonApiQuery` component (`query.requested()`) receives the parsed query:
  - `query.requested().sort()` exposes the ordered `List<SortField>` (here
    `SortField.descending("title")`).
  - `query.requested().selection()` exposes the requested `RepresentationSelection`
    (`includePaths()` and `fieldsets()`).
- Your application service executes the query and may return `JsonApiResponse<List<Article>>` to
  attach pagination `links` and `meta`, or `JsonApiNullableResponse<T>` for one optional resource
  (see [Resources and PATCH](resources-and-patch.md#top-level-metadata-and-links)).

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
GET /articles/feed?filter[status]=DRAFT&filter[status]=PUBLISHED&page[after]=art-42
Accept: application/vnd.api+json
```

`query.statuses()` receives `List.of(Status.DRAFT, Status.PUBLISHED)` in request order, and
`query.after()` receives `"art-42"`. Lists retain duplicates; a single value is not split on commas.

### Constructor and conversion rules {#constructor-and-conversion-rules}

- **Target type:** Use a Java `record` (bound via its canonical constructor) or a class with **one**
  public constructor. No setters or nested property paths are bound; dots and brackets in
  `@BindParam` are literal parameter names.
- **Declared inputs:** Every constructor parameter must carry `@BindParam("<name>")` (for
  `filter[...]`, `page[...]`, or custom opaque parameters), except at most one unannotated
  `JsonApiQuery` parameter. Do not declare `include`, `sort`, `fields`, or `fields[...]` with
  `@BindParam`; read those from `JsonApiQuery`.
- **Supported value types:** Use boxed simple reference types convertible by Spring MVC's
  `ConversionService` (such as `String`, `Integer`, `Long`, `Boolean`, `UUID`, or an `enum`—never
  primitives like `int` or `Class`), or `List<T>` of a concrete simple reference type.
- **Missing and empty values:** Missing scalars bind to `null`; missing `List<T>` parameters bind to
  `List.of()`. Explicit empty strings (`?page[after]=`) bind to `""` for `String` parameters, while
  non-`String` types must convert to a non-null result.
- **Protocol errors (`400 Bad Request`):**
  - Sending multiple occurrences for a scalar parameter fails with `INVALID_PARAMETER_CARDINALITY`.
  - Sending an opaque query parameter not declared on the DTO fails with
    `UNSUPPORTED_QUERY_PARAMETER`.
  - Conversion failures and `@Valid` violations fail with `INVALID_QUERY_PARAMETER` (see
    [Validation and errors](validation-and-errors.md#query-parameter-validation)).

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
Suppose it returns article 42, titled “News”, with `new Person("7", "Ada")` as its author.

Spring passes the request's `RepresentationSelection` and the returned articles to Core.
Core applies `fields[articles]=title,author` to each article and writes the author requested
by `include=author` in the top-level `included` array:

```json
{
  "data": [{
    "type": "articles",
    "id": "42",
    "attributes": {"title": "News"},
    "relationships": {"author": {"data": {"type": "people", "id": "7"}}}
  }],
  "included": [{
    "type": "people",
    "id": "7",
    "attributes": {"name": "Ada"}
  }]
}
```

The fieldset controls what Core writes. Your service chooses the database projection and fetches
related values. For a `JsonApiNullableResponse<T>` with no resource, a permitted explicit include
produces `"included": []`. See JSON:API 1.1 on
[including related resources](https://jsonapi.org/format/1.1/#fetching-includes) and
[sparse fieldsets](https://jsonapi.org/format/1.1/#fetching-sparse-fieldsets), and Core's
[query guide](https://jsonapi.kazforge.com/core/1.2.0/query-and-representation/) and
[representation policy options](https://jsonapi.kazforge.com/core/1.2.0/configuration/#representation-policy).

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

On conventional [relationship linkage](relationships.md) endpoints, a nonempty `include` produces
HTTP 400 with `DISALLOWED_INCLUDE_PATH` before a `POST`, `PATCH`, or `DELETE` handler runs.
On a read, the converter checks `include` when it writes a linkage document. A bodyless `GET`
that returns HTTP 204 skips this check.
