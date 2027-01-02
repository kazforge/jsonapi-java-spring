---
title: "Getting started"
description: "Install jsonapi-java-spring in Spring Boot or standalone Spring WebMVC and build your first JSON:API controller."
---

# Serve your first article with Spring Boot {#getting-started}

What does a client get when a controller returns an `Article`? Try `GET /articles/42`
with a fixed article first. You can run it without a database.

## Add the starter {#configure-the-application}

Use a [Java 21+ Spring Boot servlet MVC application](index.md#compatibility) and add
the starter from Maven Central. Using [standalone WebMVC](#standalone-webmvc)?
Register the adapter there first, then pick up at the records below.

<!-- x-release-please-start-version -->

=== "Gradle Kotlin DSL"

    ```kotlin
    dependencies {
        implementation("com.kazforge:jsonapi-java-spring-boot-starter:1.2.0")
    }
    ```

=== "Maven"

    ```xml
    <dependency>
        <groupId>com.kazforge</groupId>
        <artifactId>jsonapi-java-spring-boot-starter</artifactId>
        <version>1.2.0</version>
    </dependency>
    ```

<!-- x-release-please-end -->

The starter includes WebMVC, validation and Core's Jackson 3 runtime. Boot supplies
the mapper. You can go straight to the controller without a `WebMvcConfigurer`.

## Define the article and its author {#define-the-resource-dtos}

Put each public type in its own file in the same package as your application class.
Start with `Person.java`.

```java
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiResource;

@JsonApiResource(type = "people")
public record Person(
    @JsonApiId String id,
    @JsonApiAttribute String name) {}
```

In `Article.java`, mark the title as an attribute and the author as a relationship.

```java
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiRelationship;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import org.jspecify.annotations.Nullable;

@JsonApiResource(type = "articles")
public record Article(
    @JsonApiId String id,
    @JsonApiAttribute String title,
    @JsonApiRelationship @Nullable Person author) {}
```

## Return an article {#implement-a-first-controller}

```java
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/articles")
@JsonApiEndpoint
public class ArticleController {
    @GetMapping("/42")
    public Article get() {
        return new Article("42", "Working with JSON:API", new Person("7", "Ada"));
    }
}
```

Start the application and request the article.

```sh
curl -i -H 'Accept: application/vnd.api+json' http://localhost:8080/articles/42
```

Look for `200 OK`, `Content-Type: application/vnd.api+json` and `Vary: Accept`.

```json
{
  "data": {
    "type": "articles",
    "id": "42",
    "attributes": {"title": "Working with JSON:API"},
    "relationships": {"author": {"data": {"type": "people", "id": "7"}}}
  }
}
```

Where did Ada's name go? By default, the article identifies its author by type and ID.
You can [include Ada's details](queries-and-representation.md#include-related-resources)
in the same response.

Leave `consumes` and `produces` off these mappings. Spring checks them before the adapter
can apply the JSON:API `ext` and `profile` rules and return
`415 Unsupported Media Type` or `406 Not Acceptable`.

## Create an article and read it back {#create-an-article}

The client sends a title and an optional author identifier. Give that input its own
record so your service can assign the article ID.

```java
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiRelationship;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

@JsonApiResource(type = "articles")
public record ArticleCreateRequest(
    @JsonApiAttribute @NotBlank String title,
    @JsonApiRelationship @Nullable ResourceIdentifier author) {}
```

Replace the fixed controller with this one. From here on, `ArticleService` stands for
your own application code. Here it resolves the author, saves the new article and
looks it up by ID. For a working service, see the [reference application](#complete-runnable-examples).

```java
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/articles")
@JsonApiEndpoint
public class ArticleController {
    private final ArticleService articleService;

    public ArticleController(ArticleService articleService) {
        this.articleService = articleService;
    }

    @PostMapping
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    public ResponseEntity<Article> create(@Valid @RequestBody ArticleCreateRequest input) {
        Article created = articleService.create(input);
        return ResponseEntity.created(URI.create("/articles/" + created.id()))
            .body(created);
    }

    @GetMapping("/{id}")
    public Article get(@PathVariable("id") String id) {
        return articleService.findById(id);
    }
}
```

Send a create request to `POST /articles`:

```http
POST /articles
Content-Type: application/vnd.api+json
Accept: application/vnd.api+json

{
  "data": {
    "type": "articles",
    "attributes": {"title": "Working with JSON:API"},
    "relationships": {
      "author": {"data": {"type": "people", "id": "7"}}
    }
  }
}
```

If the service assigns ID `42` and resolves person `7` to Ada, the response is
`201 Created` with `Location: /articles/42`, the same document and the same
`Content-Type` and `Vary` headers as the GET above. Follow that location to read it back.

### Who assigns the ID?

A resource POST accepts client IDs by default. Here `allowClientGeneratedIds = false`
rejects a valid primary `data.id` with [403 Forbidden](validation-and-errors.md#default-protocol-error-reference)
after document shape and type checks, before DTO construction or Bean Validation.
Ada's ID is still allowed. A valid local ID (`lid`) stays unbound because the
[create record](https://jsonapi.kazforge.com/core/1.3.1/resources/) has no `@JsonApiLocalId`.

You can mark individual methods with `@JsonApiEndpoint`. A method annotation replaces
all class settings, so a bare one restores the defaults. The ID option affects only
resource POST. A custom runtime that cannot enforce rejection fails with
`500 RESOURCE_BINDING_FAILED` without retrying.

## Serve an optional related resource {#serve-an-optional-related-resource}

What if the article has no author? [Return an optional person](resources-and-patch.md#nullable-single-resources)
from `GET /articles/42/author` to send `{"data":null}`.

## Complete runnable examples {#complete-runnable-examples}

- [Reference application](https://github.com/kazforge/jsonapi-java-demo) — a Spring Boot and PostgreSQL API. Its [sample requests](https://github.com/kazforge/jsonapi-java-demo/blob/main/examples/spring-boot/requests.http) use UUIDs for articles, authors and reviewers.

<!-- x-release-please-start-version -->

- [Spring Boot WebMVC consumer (`examples/boot-webmvc`)](https://github.com/kazforge/jsonapi-java-spring/tree/v1.2.0/examples/boot-webmvc)
- [Standalone Jackson 3 WebMVC consumer (`examples/jackson3-webmvc`)](https://github.com/kazforge/jsonapi-java-spring/tree/v1.2.0/examples/jackson3-webmvc)

<!-- x-release-please-end -->

[Update the article with PATCH](resources-and-patch.md#partial-updates-with-patchpresence)
to change the title and keep Ada as the author.

## Standalone WebMVC {#standalone-webmvc}

In a Spring Framework **7.0.x** (minimum **7.0.9**) servlet MVC application, add the adapter:

<!-- x-release-please-start-version -->

=== "Gradle Kotlin DSL"

    ```kotlin
    dependencies {
        implementation("com.kazforge:jsonapi-java-spring-webmvc:1.2.0")
    }
    ```

=== "Maven"

    ```xml
    <dependency>
        <groupId>com.kazforge</groupId>
        <artifactId>jsonapi-java-spring-webmvc</artifactId>
        <version>1.2.0</version>
    </dependency>
    ```

<!-- x-release-please-end -->

Also add `com.kazforge:jsonapi-java-jackson3:1.3.1` for the
[Core runtime](https://jsonapi.kazforge.com/core/1.3.1/getting-started/) used below, and
a Jakarta Validation 3.1 provider such as Hibernate Validator for `@Valid`. Hibernate Validator's
default message interpolator needs a Jakarta EL implementation. If your servlet container does
not provide one, add `org.glassfish.expressly:expressly` at runtime, as the standalone example does.

Expose `JsonApi` as a bean and register the MVC components:

```java
import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.jackson3.JsonApiJackson3;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiRelationshipHttpMessageConverter;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResourceHttpMessageConverter;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorHttpMessageConverter;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiProtocolExceptionResolver;
import com.kazforge.jsonapi.spring.webmvc.media.JsonApiMediaNegotiationAdvice;
import com.kazforge.jsonapi.spring.webmvc.media.JsonApiMediaNegotiationInterceptor;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiQueryParamsArgumentResolver;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContextArgumentResolver;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContextInterceptor;
import com.kazforge.jsonapi.spring.webmvc.validation.PatchPresenceValueExtractor;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebMvc
public class JsonApiWebMvcConfig implements WebMvcConfigurer {
    private final JsonApi runtime;

    public JsonApiWebMvcConfig(JsonApi runtime) {
        this.runtime = runtime;
    }

    @Bean
    public static JsonApi jsonApi() {
        return JsonApiJackson3.jsonApi(JsonMapper.builder().build());
    }

    @Bean
    public JsonApiMediaNegotiationAdvice jsonApiMediaNegotiationAdvice() {
        return new JsonApiMediaNegotiationAdvice();
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(new JsonApiErrorHttpMessageConverter(runtime));
        builder.addCustomConverter(new JsonApiRelationshipHttpMessageConverter(runtime));
        builder.addCustomConverter(new JsonApiResourceHttpMessageConverter(runtime));
    }

    @Override
    public LocalValidatorFactoryBean getValidator() {
        var validator = new LocalValidatorFactoryBean();
        validator.setConfigurationInitializer(
            configuration -> configuration.addValueExtractor(new PatchPresenceValueExtractor()));
        return validator;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Negotiate media types before parsing the query.
        registry.addInterceptor(new JsonApiMediaNegotiationInterceptor());
        registry.addInterceptor(new JsonApiRequestContextInterceptor(runtime));
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new JsonApiRequestContextArgumentResolver());
        resolvers.add(new JsonApiQueryParamsArgumentResolver());
    }

    @Override
    public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
        // With standard @EnableWebMvc, application @ExceptionHandler methods run first.
        resolvers.add(1, new JsonApiProtocolExceptionResolver(runtime));
    }
}
```

Now [define the article and its author](#define-the-resource-dtos) and use the same controller.
