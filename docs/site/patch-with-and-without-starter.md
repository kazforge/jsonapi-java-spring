---
title: "PATCH with and without the starter"
description: "Compare the same JSON:API PATCH request in plain Spring MVC and with the Spring Boot starter."
---

# PATCH with and without the starter

Suppose an article already has an author and reviewers. This request changes its title, clears
its body, and leaves both relationships alone. The HTTP contract is the same either way:

```http
PATCH /articles/aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1
Content-Type: application/vnd.api+json
Accept: application/vnd.api+json

{
  "data": {
    "type": "articles",
    "id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1",
    "attributes": {"title": "Revised walkthrough", "body": null}
  }
}
```

A successful request returns `200 OK` with the updated article under `data`. If the title
is `" "`, both implementations should reject it before saving with `400 Bad Request` and
`Content-Type: application/vnd.api+json`:

```json
{
  "errors": [
    {
      "code": "INVALID_FIELD",
      "title": "Invalid field value",
      "source": {"pointer": "/data/attributes/title"}
    }
  ]
}
```

## Plain Spring MVC

Spring MVC routes the request and parses JSON. To expose this [JSON:API update contract](https://jsonapi.org/format/#crud-updating),
your application also needs to check the document, match `data.type` and `data.id` to the
endpoint, distinguish an absent attribute from an explicit null, and write resource and error
documents. Those pieces can live in an adapter and exception advice shared across controllers.

For example, after checking the document and its target, the adapter can use a Jackson tree
to extract this change. `get` returns Java `null` for an absent member, but a JSON null node
for an explicit `null`:

```java
JsonNode title = attributes.get("title");
if (title != null && (!title.isString() || title.asString().isBlank())) {
    throw invalidField("/data/attributes/title");
}

JsonNode body = attributes.get("body");
if (body != null && !body.isNull() && !body.isString()) {
    throw invalidField("/data/attributes/body");
}

var change = new ArticleChange(
    title == null ? null : title.asString(),
    body != null,
    body == null || body.isNull() ? null : body.asString());
```

Here `ArticleChange` is an application record: a null title means unchanged, and the body flag
distinguishes unchanged from clear. `invalidField` is an application helper mapped by advice
to the error document above. This excerpt only handles these two attributes. Media negotiation,
full document and relationship checks, and response mapping still need their own code.

## With the Spring Boot starter

On a controller annotated with `@JsonApiEndpoint`, the handler can take a typed PATCH DTO.
Its title is declared as `@JsonApiAttribute PatchPresence<@NotBlank String> title`, and
its nullable body also uses `PatchPresence`. The starter binds the document, checks the
PATCH target, runs validation, and writes the JSON:API response or protocol error:

```java
@PatchMapping("/{id}")
@JsonApiPatchTarget(ArticleResource.TYPE)
public ArticleResource update(
    @PathVariable("id") UUID id,
    @Valid @RequestBody ArticlePatchRequest request,
    JsonApiRequestContext context) {
    return articleService.update(id, request, context.representationSelection());
}
```

The service still decides what a change means, checks authorization and business rules,
and owns persistence. It applies only the members marked present. See
[Resources and PATCH](resources-and-patch.md) and [Validation and errors](validation-and-errors.md).

Try the title-and-body PATCH in
[`requests.http`](https://github.com/kazforge/jsonapi-java-demo/blob/main/examples/spring-boot/requests.http)
after creating an article. The reference app has the full
[controller](https://github.com/kazforge/jsonapi-java-demo/blob/main/examples/spring-boot/src/main/java/com/kazforge/jsonapi/demo/controller/ArticleController.java)
and [PATCH DTO](https://github.com/kazforge/jsonapi-java-demo/blob/main/examples/spring-boot/src/main/java/com/kazforge/jsonapi/demo/dto/ArticlePatchRequest.java).
