# JSON:API for Springdoc

Add `jsonapi-java-springdoc` alongside the JSON:API Spring Boot starter.
Springdoc's `/v3/api-docs` then describes supported `@JsonApiEndpoint` handlers
using OpenAPI 3.1 and [JSON:API 1.1](https://jsonapi.org/format/).
Ordinary MVC endpoints are unchanged.

Resource GET, POST and typed PATCH use the configured Core mapping for
records, JavaBeans and immutable DTOs. Request constraints follow the MVC
validation groups. A plain PATCH attribute rejects explicit null. A
`PatchPresence` attribute accepts null unless validation rules exclude it.
Omission skips validation of the wrapped value.

Relationship GET and PATCH support to-one and to-many linkage. Use
`JsonApiToOneRelationship` for nullable linkage and `List<ResourceIdentifier>`
for to-many linkage, including POST and DELETE. Empty linkage is `null` or `[]`.
Response schemas for `included` follow the configured relationship permissions,
maximum include depth and resource count. Cycles reuse the same resource type.

The module documents protocol errors and declared error responses. Document
business statuses and application-specific query parameters yourself.
Use Swagger annotations or Springdoc customizers for overrides. For example,
an `@ApiResponse` for 409 keeps the generated request and success schemas.
Use a field `@Schema` for custom formats. The module logs a warning when it
cannot generate a JSON:API schema. Enable `DEBUG` for
`com.kazforge.jsonapi.spring.springdoc` to see individual mapping limitations.

Run `./gradlew :jsonapi-java-springdoc:check` with JDK 21 to test the preview.
Gradle resolves the pinned Core snapshot automatically.
