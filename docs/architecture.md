# Architecture

Once Spring MVC matches a marked handler, the WebMVC adapter negotiates the JSON:API media
type, prepares request context, and adapts MVC arguments and return values. Core owns query
syntax, document validation, resource mapping, and serialization. The application
owns route identity, authorization, query execution, persistence, and domain validation.

## Repository structure

| Module | Responsibility |
| --- | --- |
| [WebMVC adapter](../jsonapi-java-spring-webmvc) | Interceptors, argument resolvers, message converters, and exception handling for marked MVC endpoints. |
| [Boot starter](../jsonapi-java-spring-boot-starter) | Wires the adapter into Boot-managed servlet MVC with Boot's Jackson 3 mapper and validation provider. Application-supplied runtime and converter beans take precedence. |
| [Springdoc](../jsonapi-java-springdoc) | Adds OpenAPI 3.1 schemas for JSON:API endpoints when included alongside the starter. |
| [Boot example](../examples/boot-webmvc) | Exercises the starter through embedded HTTP tests. |
| [Standalone example](../examples/jackson3-webmvc) | Exercises explicit MVC wiring against Core's released Jackson 3 runtime. |

## Dependency boundary

The starter depends on the adapter. The adapter depends on Core's public API and query
artifacts from Maven Central, Spring WebMVC, and the Servlet and Jakarta Validation APIs.
Its production packages are null-marked. It accepts a configured `JsonApi` runtime and has
no Boot or Jackson dependency, even in tests. Standalone applications supply the runtime,
validation provider, and MVC wiring. The local
[build conventions](../build-logic) have no runtime role.
[Adapter boundary](adr/0002-neutral-webmvc-adapter-boundary.md) · [Starter wiring](adr/0012-boot-managed-webmvc-starter.md)

## Request boundary

A controller or handler method opts into the JSON:API pipeline with `@JsonApiEndpoint`. A method marker
replaces the controller's settings. Resource is the default role, including for related-resource
URLs. The relationship role selects linkage, so the same HTTP verb can have different binding rules.

After media negotiation, the request-context interceptor passes only the raw servlet query
string to Core. The servlet request caches the parsed query by raw input across redispatch.
The interceptor rebuilds the method and endpoint role for each matched handler and clears
the context for ordinary handlers. Converters use the current dispatch's request attributes.
Controllers can consume the parsed query or bind exact decoded names to constructor arguments.
The application defines filters, pagination, and which related values it may load and disclose.
[Query guide](site/queries-and-representation.md) · [Request context](adr/0004-operation-aware-request-and-query-context.md) · [Query policy](adr/0010-keep-filter-and-page-semantics-application-owned.md) · [Constructor binding](adr/0011-explicit-constructor-query-binding.md)

On a conventional resource POST or PATCH, the interceptor checks requested include paths and
sparse fieldsets before MVC binds arguments or invokes the handler. It resolves the declared
response resource type and validates the selection with the `JsonApi` runtime supplied to
`JsonApiRequestContextInterceptor`. Boot passes that same runtime to its default resource converter.
Custom converters must use it too so validation and serialization apply the same policy.
When Core rejects a selection, the adapter returns a query error only for a static failure
attributed to a requested parameter. An unsupported return type or runtime is a configuration
error. A declared bodyless response rejects nonempty includes and supplied fieldsets. A typed
handler that sometimes returns 204 still uses its declared schema. Explicit document writers
own their selection policy.

The check loads no data. If the handler returns only an identifier for a permitted include,
Core can still fail to serialize the response. The client then receives a 500 even though
the application may already have saved the change.
[Representation selection on mutations](site/validation-and-errors.md#representation-selection-on-mutations)

The resource converter reads each create or PATCH body once through Core. The endpoint chooses
whether Core accepts client-generated IDs on create. PATCH requires trusted route identity
before reading the body. Core validates the update against that identity and binds a
typed DTO or an explicit command. The relationship converter instead uses the handler's
declared cardinality and Core's linkage reader. Explicit null to-one linkage can clear a
relationship. Resolving identifiers and applying changes belong to the application.
[Resource binding](site/resources-and-patch.md) · [PATCH decision](adr/0007-presence-aware-resource-patch-binding.md) · [Linkage decision](adr/0009-operation-aware-relationship-linkage-binding.md)

Conventional linkage POST, PATCH, and DELETE reject nonempty includes before invocation, even
with an optional body or a bodyless response. This also applies when a handler binds linkage and
writes its own document. For reads, the converter checks includes when it writes a linkage body.
[Relationship guide](site/relationships.md)

## Protocol errors and document transport

The protocol resolver runs after Spring's exception handlers (including Boot Problem Details
advice when enabled) and before default status handling. It checks the matched handler because
negotiation or parsing can fail before context exists. It translates known input failures and
preserves declared HTTP error statuses and applicable headers. Unrecognized exceptions stay
with Spring. Invalid endpoint declarations and runtime configuration failures are server errors.
[Error handling and transport](adr/0005-safe-protocol-errors-and-explicit-document-transport.md)

### Body validation

MVC applies the application's validator to the bound DTO when validation is requested. Create
and typed PATCH require source-aware binding, with no second read or fallback. The source
snapshot belongs to that DTO instance and dispatch. The resolver reports proven document locations and omits rejected values and
validation messages. On PATCH, omitted ordinary attributes reach the validator as Java null.
The `PatchPresence` extractor skips omitted members and validates supplied values, including
explicit null. Included resources do not undergo separate bean validation.
[Validation guide](site/validation-and-errors.md)

### Application errors

Controllers and application advice wrap Core `ErrorObject` values in a `JsonApiErrorResponse`
for the adapter's error converter. The converter checks the originally matched endpoint even
when the advice is unmarked.
Spring carries the chosen HTTP status and headers. The converter preserves each error object's
own status. Generated validation errors omit that member, so advice can reuse them with a
different HTTP status.
[Application error responses](adr/0008-explicit-webmvc-application-error-responses.md)

### Shared document transport

Core writes conventional resources with the request's representation selection. A nullable
single-resource response can carry explicit null data, while an ordinary null return stays
bodyless. Core writes linkage through its relationship API. For advanced and error responses,
the document writer takes a neutral document and preserves its explicit envelope. Core's
resource version default applies only to resource writes. Raw reads require an explicit Core
document read context.

The adapter buffers serialization before touching servlet output. On resource GET or HEAD,
an unknown or denied requested include can produce a query error at write time. Other
serialization failures produce a safe 500, bodyless if even the error document cannot be
serialized. The writer preserves status and applicable headers when resetting uncommitted
output. JSON:API responses use the bare media type and merge `Vary: Accept`, even on a 406.
The adapter leaves committed output alone and never retries transport I/O.

## Compatibility

The adapter compiles against its published minimum of Spring Framework 7.0.9 on the 7.0.x
line, with Java 21, Servlet 6.1, Jakarta Validation 3.1, and Core 1.2.0. The starter
supports Boot 4.1.x from 4.1.2 and uses Boot's managed Jackson version. The adapter, starter
and opt-in Springdoc module publish together, independently of Core. Both examples remain unpublished.
[Framework policy](adr/0003-spring-framework-compatibility-policy.md) · [Release lifecycle](adr/0006-independent-spring-release-lifecycle.md)

CI runs the full build at the supported minimum. The forward-compatibility job tests the
adapter, Boot example and Springdoc integration against the current targets in the version catalog.
The standalone example always uses the current Spring target. Updating test targets does
not change the published support floor or supported lines.
[Version catalog](../gradle/libs.versions.toml) · [CI matrix](../.github/workflows/build.yml)
