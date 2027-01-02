---
title: "Validation and errors"
description: "Validate JSON:API request bodies and query parameters, understand default protocol errors, and return application error documents."
---

# Help a client fix a request {#validation-and-errors}

Try sending `"title": null` in [a PATCH to article 42](resources-and-patch.md#partial-updates-with-patchpresence).
The error response points the client to `/data/attributes/title`.

## Validate the request body {#request-body-validation}

Use `@Valid @RequestBody` on a create or typed PATCH parameter. In `ArticlePatch`,
`PatchPresence<@NotBlank String> title` lets the editor leave the title alone.
Supplying null or a blank string violates `@NotBlank`.

### Find the field in the request {#default-validation-error-responses}

The default response is `400 Bad Request` with `Content-Type: application/vnd.api+json`
and `Vary: Accept`. Follow `source.pointer` into the submitted JSON.

```json
{
  "errors": [
    {
      "code": "INVALID_FIELD",
      "title": "Invalid field value",
      "source": {
        "pointer": "/data/attributes/title"
      }
    }
  ]
}
```

A property violation uses `INVALID_FIELD` and “Invalid field value”. When a required
child is missing from `"section": {}`, the pointer can stop at the nearest supplied
ancestor, `/data/attributes/section`. For an omitted top-level attribute there may be
no location to report, so the error has no `source`. A constraint on the resource
itself produces `INVALID_RESOURCE`, “Invalid resource” and the pointer `/data`.

The response leaves out rejected values, constraint messages and Spring binding codes.
Body validation errors also omit `status` so [your advice can change the HTTP status](#overriding-the-body-validation-http-status)
without rewriting the errors.

### Validate only supplied changes {#validating-patchpresence-members}

`PatchPresenceValueExtractor` skips omitted fields and passes supplied values,
including null, to Jakarta Validation. Boot registers it even for a custom
`LocalValidatorFactoryBean`. For [standalone MVC](getting-started.md#standalone-webmvc),
register it in `getValidator()`.

- To prevent clearing the author, use `PatchPresence<@NotNull ResourceIdentifier>`.
- To validate a supplied section, use `PatchPresence<@Valid Section>`. If the section
  replaces the whole object, its required children still have to be present.
- To require at least one change, put a class-level constraint on the PATCH record
  and inspect the wrappers directly.

## Point to a query parameter {#query-parameter-validation}

Try `GET /articles?page%5Bsize%5D=0`. The [search record](queries-and-representation.md#filtering-numbered-pagination-and-sort)
requires at least one item per page. With `@Valid @JsonApiQueryParams`, MVC validates
the record after construction and returns `400 Bad Request` with the decoded name.

```json
{
  "errors": [
    {
      "status": "400",
      "code": "INVALID_QUERY_PARAMETER",
      "title": "Invalid query parameter",
      "source": {
        "parameter": "page[size]"
      }
    }
  ]
}
```

A violation on an element of `List<@NotBlank String>` also identifies the supplied key.
Violations on missing parameters (such as `@NotNull` when `page[number]` was omitted) and
class-level query constraints omit `source`. For non-record POJO query DTOs, compile with
`-parameters` and use matching constructor parameter and property names so field violations map back
to their `@BindParam` keys.

## Standard MVC and status errors {#standard-mvc-and-status-errors}

If your service uses UUIDs, replace the string-based GET in
[the controller](getting-started.md#create-an-article). Import `java.util.UUID`,
`org.springframework.http.HttpStatus` and `org.springframework.web.server.ResponseStatusException`.

```java
@GetMapping("/{id}")
public Article get(@PathVariable("id") UUID id) {
    return articleService.findByUuid(id)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
}
```

A malformed UUID fails before the controller runs with `400 INVALID_ARGUMENT`.
A valid UUID that the service cannot find reaches the handler and yields `404 Not Found`.
Unsupported server-side conversions return `500 Internal Server Error`.

Exceptions using `ResponseStatusException`, `ErrorResponse` or `@ResponseStatus` retain their
HTTP error status and applicable headers. The default JSON:API response omits exception messages
and details.

Application exception handlers take precedence. When `spring.mvc.problemdetails.enabled=true`
and Boot’s Problem Details advice handles an exception first, MVC can return
`application/problem+json` even when `Accept` lists only `application/vnd.api+json`.
A rejected client-generated ID retains HTTP 403 in that representation.

Use [`JsonApiErrorResponse`](#application-and-domain-errors) when you need custom error codes,
messages or source pointers.

## Application and domain errors (`JsonApiErrorResponse`) {#application-and-domain-errors}

An unknown article and an unknown person can both give a 404. To help the client
tell them apart, give the missing article its own code. Here `ArticleService`
throws your application's `ArticleNotFoundException`.

```java
import com.kazforge.jsonapi.core.model.ErrorObject;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = ArticleController.class)
public class ArticleErrorAdvice {
    @ExceptionHandler(ArticleNotFoundException.class)
    public ResponseEntity<JsonApiErrorResponse> handleNotFound() {
        ErrorObject error = ErrorObject.builder()
            .status("404")
            .code("ARTICLE_NOT_FOUND")
            .title("Article not found")
            .build();
        return ResponseEntity.status(404)
            .body(JsonApiErrorResponse.of(error));
    }
}
```

Spring sets the HTTP status and headers. `JsonApiErrorHttpMessageConverter` writes
each `ErrorObject` as supplied, including its `status`. You can also use
`@ResponseStatus` and return `JsonApiErrorResponse` directly from a controller or advice.

Pass a list to `JsonApiErrorResponse.of` for several errors. Add document members with
`withMeta`, `withLinks` or `withJsonApi`. The converter checks the original resource
or relationship handler for `@JsonApiEndpoint`, so the advice needs no marker
and ordinary MVC handlers keep their usual behavior.

## Overriding the body-validation HTTP status {#overriding-the-body-validation-http-status}

Prefer `422 Unprocessable Content` for an invalid body? Spring runs your exception
handlers before `JsonApiProtocolExceptionResolver`. Reuse the field errors and
pointers with `JsonApiErrorResponse.fromValidation`.

```java
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = ArticleController.class)
public class ValidationAdvice {
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<JsonApiErrorResponse> handleInvalidBody(
            HttpServletRequest request,
            MethodArgumentNotValidException failure)
            throws MethodArgumentNotValidException {
        JsonApiErrorResponse errors = JsonApiErrorResponse.fromValidation(request, failure)
            .orElseThrow(() -> failure);
        return ResponseEntity.status(422).body(errors);
    }
}
```

`fromValidation` returns a non-empty `Optional` only when `failure` targets the create or typed
PATCH DTO instance bound in the current dispatch. Re-throwing `failure` when `fromValidation`
returns empty delegates unrelated validation failures to the remaining exception-resolver chain.

## Spring Security failures before MVC {#spring-security-failures}

When Spring Security rejects a request before MVC dispatch, the JSON:API MVC exception resolver
never sees it. In your existing [Spring Security handler](https://docs.spring.io/spring-security/reference/servlet/architecture.html#servlet-exceptiontranslationfilter),
use the [`JsonApiDocumentResponseWriter` bean](configuration.md#advanced-document-responses)
to write the error document before the response is committed.

Your handler chooses the HTTP status, sets any required scheme-specific headers and decides
whether [JSON:API is acceptable](https://jsonapi.org/format/1.1/#content-negotiation-servers).
The writer does not negotiate `Accept`.

```java
var forbidden = JsonApiDocument.withError(ErrorObject.builder()
    .status("403").code("FORBIDDEN").title("Forbidden").build());
writer.write(forbidden, HttpStatus.FORBIDDEN.value(), response);
```

## Default protocol error reference {#default-protocol-error-reference}

`JsonApiProtocolExceptionResolver` translates known protocol and input failures on
`@JsonApiEndpoint` handlers into JSON:API error documents:

| HTTP status | Failure condition | Error `code` | `source` member |
| --- | --- | --- | --- |
| `400 Bad Request` | Malformed JSON or invalid JSON:API document structure | Core [`CodecFailureCategory`](https://jsonapi.kazforge.com/core/1.3.1/diagnostics/#what-failed) (`MALFORMED_JSON`, `UNEXPECTED_TOKEN`, `DUPLICATE_MEMBER`, `LOCAL_VALIDATION`, `AGGREGATE_VALIDATION`) | Omitted |
| `400 Bad Request` | Unknown PATCH member, resource type mismatch, relationship cardinality mismatch, or identifier conversion failure | Core [`MappingDiagnostic`](https://jsonapi.kazforge.com/core/1.3.1/diagnostics/#what-failed) (`UNKNOWN_PATCH_MEMBER`, `RESOURCE_TYPE_MISMATCH`, `RELATIONSHIP_CARDINALITY_MISMATCH`, `IDENTIFIER_CONVERSION_FAILED`) or `INVALID_REQUEST_DOCUMENT` | Omitted |
| `400 Bad Request` | Core rejects explicit JSON null on an ordinary typed PATCH attribute | `UNSUPPORTED_ATTRIBUTE_VALUE` | `source.pointer` at the supplied null |
| `400 Bad Request` | Supplied read-only typed PATCH attribute, relationship linkage, resource `meta` or relationship `meta` | `NON_DESERIALIZABLE_PROPERTY` | `source.pointer` at the supplied member |
| `400 Bad Request` | Typed relationship reference with `lid` or with identifier `meta` and no `RelationshipLinkage` wrapper | `UNSUPPORTED_REFERENCE_LOCAL_ID` or `UNSUPPORTED_REFERENCE_IDENTIFIER_META`, respectively | Omitted |
| `400 Bad Request` | Invalid query syntax, repeated `include`/`sort`/`fields`, or disallowed or over-depth `include` on resource `GET`/`HEAD` or relationship linkage | Core [`QueryDiagnostic`](https://jsonapi.kazforge.com/core/1.3.1/diagnostics/#what-failed) (e.g. `INVALID_FIELDSET_SYNTAX`, `INVALID_PARAMETER_CARDINALITY`, `DISALLOWED_INCLUDE_PATH`) | `source.parameter` when decoded |
| `400 Bad Request` | Invalid representation selection on a typed resource `POST` or `PATCH` | `INVALID_INCLUDE_PATH`, `DENIED_RELATIONSHIP_INCLUDE`, `INCLUDE_DEPTH_EXCEEDED`, `INVALID_FIELDSET_FIELD`, or `DENIED_FIELDSET_FIELD` | `source.parameter` with decoded `include` or `fields[TYPE]` |
| `400 Bad Request` | Nonempty include or a supplied fieldset on a declared bodyless resource `POST` or `PATCH` | `DISALLOWED_INCLUDE_PATH` or `DISALLOWED_FIELD` | `source.parameter` |
| `400 Bad Request` | Undeclared opaque query parameter on `@JsonApiQueryParams` | `UNSUPPORTED_QUERY_PARAMETER` | `source.parameter` |
| `400 Bad Request` | `@JsonApiQueryParams` conversion failure or `@Valid` violation | `INVALID_QUERY_PARAMETER` | `source.parameter` when supplied |
| `400 Bad Request` | `@Valid @RequestBody` create or typed PATCH violation | `INVALID_FIELD` or `INVALID_RESOURCE` | `source.pointer` when proven |
| `400 Bad Request` | Other validation failure on an opted-in handler | `INVALID_REQUEST` | Omitted |
| `400 Bad Request` | Invalid MVC argument, such as a malformed UUID path variable | `INVALID_ARGUMENT` | Omitted |
| `403 Forbidden` | Resource POST rejects a supplied primary ID | `CLIENT_GENERATED_ID_NOT_ALLOWED` | `source.pointer: "/data/id"` |
| `406 Not Acceptable` | `Accept` header cannot be satisfied by bare `application/vnd.api+json` | `NOT_ACCEPTABLE` | `source.header: "Accept"` |
| `409 Conflict` | Resource `PATCH` body `type` or `id` conflicts with endpoint route identity | `ENDPOINT_IDENTITY_MISMATCH` | Omitted |
| `415 Unsupported Media Type` | Request body does not use valid `application/vnd.api+json` | `UNSUPPORTED_MEDIA_TYPE` | `source.header: "Content-Type"` |
| `500 Internal Server Error` | Invalid PATCH DTO declaration, unsupported MVC conversion, server-side request binding, or representation validation configuration failure | `RESOURCE_BINDING_FAILED` | Omitted |
| `500 Internal Server Error` | Response serialization failure, including a selected include with an identity-only reference | `RESPONSE_SERIALIZATION_FAILED` | Omitted |

### Representation selection on mutations

After handler matching and media negotiation, Spring parses the query and checks
the selection before binding arguments or calling your POST or PATCH handler.
If both the selection and the body are invalid, the selection error wins.
Application exception handlers keep their usual priority.

The declared response tells Spring which fields and relationships it can check.

- Use a single resource or an iterable of one resource type. You can wrap either
  in `JsonApiResponse`, or one optional resource in `JsonApiNullableResponse`.
  All of these can sit inside `ResponseEntity`. Spring resolves inherited generic
  arguments and checks the declared type even if the handler sometimes returns 204.
- Match the declared mapping to the one the writer uses. A selection with raw or
  unresolved types, wildcards, dynamic or heterogeneous mappings, arrays, async
  returns or extra envelope layers produces a configuration error.
- Decide how to handle selection yourself for explicit error responses, raw
  documents and handlers that write directly to the servlet response.

An omitted include and `include=` both allow the mutation when supplied alone. A typed document
omits `included` for the former and writes an empty array for the latter. A present empty fieldset
selects no fields of its type. Core checks the primary and included target schemas it can reach from
the selection, including when the primary data is empty or null. The check performs no resource
loading. See [Core's representation validation guide](https://jsonapi.kazforge.com/core/1.3.1/query-and-representation/#validate-the-selection-before-changing-data).

Pass the same configured runtime to the request-context interceptor and resource converter. Boot
does this through its `JsonApi` bean. Use that bean in a replacement converter as well. A runtime
used for selected resource mutations must implement Core's `JsonApiResources.validateRepresentation`.

[Customize the runtime and MVC configuration](configuration.md).
