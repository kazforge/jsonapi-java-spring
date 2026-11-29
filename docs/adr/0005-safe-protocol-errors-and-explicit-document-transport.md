# ADR 0005: Safe protocol errors and explicit document transport

Status: Accepted

Date: 2026-10-12

## Context

Negotiation and query preparation can fail before controller execution or request context
construction. A controller-only error advice cannot be the foundation's sole error boundary.
The neutral runtime already owns JSON serialization and public error/document values.

## Decision

Use an explicitly registered, endpoint-scoped `HandlerExceptionResolver` for typed media,
query and document-read failures. Use fixed titles and diagnostic codes, retaining decoded
query parameter attribution but never exception messages. Classify these as 406/415 or 400;
do not classify arbitrary mapping, validation or application failures as request errors.

For matched resource or relationship handlers, also translate Spring MVC method-argument type
mismatches to safe 400 responses and unsupported conversions to 500. After the specific
protocol and validation classifications, preserve declared 4xx/5xx statuses from `ErrorResponse`
or merged exception `@ResponseStatus` metadata. Use fixed status titles and omit exception
content and unproven sources. Retain applicable status headers while the document writer supplies
representation and framing metadata. Place the resolver after Spring's `@ExceptionHandler`
resolver, so application advice and explicitly enabled Boot ProblemDetails advice retain their
normal precedence. Explicit application errors remain available through ADR 0008.

For Spring request-body validation on a successfully bound create or typed resource PATCH DTO,
translate `MethodArgumentNotValidException` into safe field and object errors. Attribution is
limited to the bound target in the current dispatch. Translate Jakarta Validation nodes to
logical property names and proven indices, then use the same binding operation's Core source
snapshot to select an existing pointer or meaningful ancestor. Never infer wire names, rebind
the request, or expose validation messages or rejected values. Other Spring validation failures
on opted-in handlers keep the generic protocol fallback. Generated validation errors omit
per-error `status`, so a preceding application exception handler can reuse the same body and
override only the default HTTP 400 through the error response seam in ADR 0008.

Share a neutral document response writer with explicit advanced callers. It accepts a
caller-supplied `JsonApi` runtime and public `JsonApiDocument`, not a new Spring document model.
Raw request reads require explicit `DocumentReadContext` through the runtime; no generic raw
request binding is added. Conventional DTO binding and application error helpers remain separate.

Serialize before response mutation. Output failures at this serialization boundary are safe
500 responses, falling back to bodyless 500 if error serialization also fails. Log serialization
failures server-side; reset uncommitted output mode while preserving headers so previously selected
servlet writers cannot change the UTF-8 representation. Do not retry transport I/O or replace
committed output. JSON:API error responses use the JSON:API media type even for 406 and merge
`Vary: Accept`.

## Consequences

The completed public foundation comprises the endpoint marker, media interceptor/advice,
request context/interceptor/argument resolver, protocol resolver, and explicit document writer.
Applications register these seams explicitly and choose/configure their neutral runtime.
Runtime document defaults are preserved by delegation. Rely on explicit neutral Gradle dependencies,
compilation, behavioral tests and existing CI rather than custom boundary scanners or extra build
infrastructure. The Spring compatibility policy remains in ADR 0003; Java 21 and Servlet 6.1
remain unchanged.
This extends ADRs 0002 and 0004 without changing their request semantics.
