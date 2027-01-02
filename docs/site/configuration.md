---
title: "Configuration"
description: "Configure standalone WebMVC, customize Spring Boot defaults, inspect a request or write a JSON:API document directly."
---

# Configure Spring MVC {#configuration}

You can allow `include=author` with a single
[representation policy](queries-and-representation.md#include-related-resources)
bean and keep the starter's runtime and converters.

## Choose a Boot override {#spring-boot-auto-configuration}

| To customize | What to provide |
| --- | --- |
| Representation | A `RepresentationPolicy` bean for the default runtime. |
| Runtime | A `JsonApi` bean to replace the runtime built from Boot's `JsonMapper`. |
| Error handling | A `JsonApiProtocolExceptionResolver` bean replaces the [default error handling](validation-and-errors.md#standard-mvc-and-status-errors) for JSON:API endpoints. |
| Document writer or media negotiation advice | A bean of type `JsonApiDocumentResponseWriter` or `JsonApiMediaNegotiationAdvice` replaces the corresponding default. |

## Custom `JsonApi` runtime {#custom-jsonapi-runtime}

The starter uses Boot's `tools.jackson.databind.json.JsonMapper`. It picks up your
modules, serializers, deserializers and settings such as `spring.jackson.property-naming-strategy`.

Suppose every resource response should include `"jsonapi": {"version": "1.1"}`.
Build a `JsonApi` bean with the same mapper and set a default version.
You can also configure an `IdentifierConverter`, `RelationshipLinkageMapper` or
`ResourceDecoratorRegistry` on [Core's builder](https://jsonapi.kazforge.com/core/1.3.1/configuration/).

```java
import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.jackson3.JsonApiJackson3;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class CustomRuntimeConfig {
    @Bean
    public JsonApi jsonApi(JsonMapper mapper) {
        return JsonApiJackson3.builder(mapper)
            .jsonApiVersion("1.1")
            .build();
    }
}
```

When you supply `JsonApi`, the starter does not apply a separate `RepresentationPolicy` bean to it.
To keep that policy, inject it into this factory method and call `.representationPolicy(policy)`
on the builder.
Custom `JsonApi` implementations must support Core's source-aware `readCreateWithSources` and
`bindPatchWithSources` operations for conventional resource create and typed PATCH binding.

## Replace a converter or resolve PATCH identity centrally {#custom-converter-and-programmatic-patch-identity}

The starter adds its resource, relationship and error converters through
`ServerHttpMessageConvertersCustomizer`. Its defaults leave `RestClient` and
`RestTemplate` alone.

If you declare a converter bean, the starter skips only the matching customizer.
Boot collects `HttpMessageConverter` beans for both servers and clients.
For a server-only replacement, use the customizer below and keep the converter
itself out of the bean registry.

For a single route, use [`@JsonApiPatchTarget`](resources-and-patch.md#declare-trusted-route-identity).

To resolve identity centrally, construct the converter with a callback instead. This example
recognizes only the article route and takes the ID from the matched path.

```java
import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.validation.EndpointIdentity;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResourceHttpMessageConverter;
import java.util.Map;
import org.springframework.web.servlet.HandlerMapping;

// In your configuration class:
private static JsonApiResourceHttpMessageConverter articleConverter(JsonApi runtime) {
    return new JsonApiResourceHttpMessageConverter(runtime, request -> {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if ("/articles/{id}".equals(pattern) && variables instanceof Map<?, ?> path
                && path.get("id") instanceof String id && !id.isBlank()) {
            return new EndpointIdentity("articles", id);
        }
        return null;
    });
}
```

=== "Spring Boot"

    To keep the replacement server-only, declare a customizer bean. A customizer alone does
    not suppress the starter's default, so replace that converter **in the list** rather than
    adding a second converter for the same requests:

    ```java
    import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
    import org.springframework.context.annotation.Bean;

    @Bean
    ServerHttpMessageConvertersCustomizer articleConverters(JsonApi runtime) {
        var replacement = articleConverter(runtime);
        return builder -> builder.configureMessageConvertersList(converters ->
            converters.replaceAll(converter -> converter instanceof JsonApiResourceHttpMessageConverter
                ? replacement : converter));
    }
    ```

    If client visibility is acceptable, expose the result of `articleConverter(runtime)` as a
    `JsonApiResourceHttpMessageConverter` bean instead of registering the customizer.

=== "Standalone WebMVC"

    In the [standalone setup](#standalone-webmvc), replace the resource
    converter registration in `configureMessageConverters` with:

    ```java
    builder.addCustomConverter(articleConverter(runtime));
    ```

The callback takes precedence over `@JsonApiPatchTarget` for every resource `PATCH` body read.
Handle each supported route; returning `null` produces a `500` configuration error.

## Configure MVC manually in Spring Boot {#manual-webmvc-ownership}

Adding `@EnableWebMvc` disables Boot's `WebMvcAutoConfiguration`. That also turns off
`JsonApiWebMvcAutoConfiguration`, so [register the components yourself](#standalone-webmvc).

To keep Boot’s MVC setup and register just the JSON:API components yourself,
exclude the adapter’s auto-configuration.

```java
import com.kazforge.jsonapi.spring.boot.JsonApiWebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(exclude = JsonApiWebMvcAutoConfiguration.class)
public class Application {}
```

## Set up standalone WebMVC {#standalone-webmvc}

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

Continue with [the article and author records](getting-started.md#define-the-resource-dtos)
and the controller in Getting started.

## Inspecting request context directly (`JsonApiRequestContext`) {#inspecting-request-context-directly}

To inspect the parsed query directly, replace your `GET /articles` handler with this version.
Other opted-in handlers can also accept `JsonApiRequestContext` or look it up with
`JsonApiRequestContext.find(httpServletRequest)`:

```java
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContext;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;

@GetMapping
public List<Article> list(JsonApiRequestContext context) {
    var selection = context.representationSelection();
    var sort = context.query().sort();
    var rawFilters = context.query().filter();
    return articleService.findAll(rawFilters, sort, selection);
}
```

- `context.method()` returns Spring's `HttpMethod`.
- `context.primaryDataContext()` returns `PrimaryDataContext.RESOURCE` or
  `PrimaryDataContext.RELATIONSHIP`.
- `context.query()` returns the immutable `JsonApiQuery` (`selection()`, `sort()`, `filter()`,
  `page()`, `unprocessed()`).

## When the author is optional {#nullable-related-resources}

Use [`JsonApiNullableResponse<Person>`](resources-and-patch.md#nullable-single-resources)
to keep field and include checks even when the author is absent.

## Write a document directly {#advanced-document-responses}

Use `JsonApiDocumentResponseWriter` for a links-only or meta-only relationship,
top-level members beyond `DocumentEnvelope`, or a document where you assemble
primary and included resources yourself. For example, [write a relationship with a related link](relationships.md#return-linkage-with-links-and-metadata).

Boot supplies the writer bean. In standalone WebMVC, expose `new JsonApiDocumentResponseWriter(runtime)`
as a bean. The writer sets `Content-Type: application/vnd.api+json` and `Vary: Accept` and returns
a safe `500` if serialization fails. See Core's
[Relationships and documents guide](https://jsonapi.kazforge.com/core/1.3.1/relationships-and-documents/#preserve-document-state)
for document shapes and low-level authoring.

To describe the controller in OpenAPI 3.1, [add Springdoc](springdoc.md).
