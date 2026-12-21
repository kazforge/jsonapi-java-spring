package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use;
import com.kazforge.jsonapi.representation.RepresentationPolicy;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.JsonApiPatchTarget;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import com.kazforge.jsonapi.spring.webmvc.internal.LinkageBody;
import com.kazforge.jsonapi.spring.webmvc.request.*;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import jakarta.validation.Validator;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.models.MethodAttributes;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;

@NullMarked
record Documents(
    JsonApi runtime,
    Validator validator,
    RepresentationPolicy policy,
    SpringDocConfigProperties config,
    GenericResponseService responseService)
    implements GlobalOperationComponentsCustomizer {
  private static final System.Logger LOGGER = System.getLogger(Documents.class.getName());

  @Override
  public Operation customize(Operation operation, HandlerMethod handler) {
    return operation;
  }

  @Override
  public Operation customize(Operation operation, Components components, HandlerMethod handler) {
    var endpoint = JsonApiHandlers.findEndpoint(handler);
    if (endpoint == null || !config.isOpenapi31()) return operation;
    var mapping = handler.getMethodAnnotation(RequestMapping.class);
    if (mapping == null || mapping.method().length == 0)
      return skip(operation, handler, "Unresolved HTTP method");
    var body =
        Arrays.stream(handler.getMethodParameters())
            .filter(parameter ->
                parameter.hasParameterAnnotation(
                    org.springframework.web.bind.annotation.RequestBody.class))
            .findFirst()
            .orElse(null);
    boolean linkage = endpoint.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    if (!supported(mapping.method(), body, linkage))
      return skip(operation, handler, "Unsupported method or request body");
    var staged = Json31.mapper().convertValue(operation, Operation.class);
    var stagedComponents = Json31.mapper().convertValue(components, Components.class);
    var schemas = new WireSchemas(runtime, policy, validator, stagedComponents);
    try {
      var method = mapping.method()[0];
      var request = staged.getRequestBody();
      if (body != null && request != null && request.get$ref() == null) {
        var type = body.getGenericParameterType();
        request.setContent(
            merge(
                request.getContent(),
                type,
                requestOverrides(handler, body),
                () ->
                    linkage
                        ? WireSchemas.linkage(type)
                        : input(schemas, endpoint, handler, method, body)));
      }
      responses(staged.getResponses(), handler, schemas, linkage);
      protocolErrors(staged.getResponses(), schemas, endpoint, method, body != null);
      queryParameters(staged, handler, schemas);
      if (!schemas.notes.isEmpty())
        LOGGER.log(
            System.Logger.Level.DEBUG,
            () ->
                "JSON:API schema for "
                    + handler.getShortLogMessage()
                    + ": "
                    + String.join(", ", schemas.notes));
      publishSchemas(components, stagedComponents);
      return staged;
    } catch (UnsupportedOperationException ex) {
      return skip(
          operation,
          handler,
          Objects.requireNonNullElse(ex.getMessage(), "Unsupported JSON:API mapping"));
    } catch (RuntimeException ex) {
      LOGGER.log(
          System.Logger.Level.WARNING,
          () -> "Failed to generate JSON:API schema for " + handler.getShortLogMessage(),
          ex);
      return operation;
    }
  }

  private static boolean supported(
      RequestMethod[] methods, @Nullable MethodParameter body, boolean linkage) {
    if (body == null)
      return methods.length == 1
          && (methods[0] == RequestMethod.GET || methods[0] == RequestMethod.DELETE);
    if (linkage)
      return Arrays.stream(methods)
          .allMatch(method ->
              LinkageBody.supports(
                  HttpMethod.valueOf(method.name()), body.getGenericParameterType()));
    return methods.length == 1
        && (methods[0] == RequestMethod.POST || methods[0] == RequestMethod.PATCH);
  }

  private static Schema<?> input(
      WireSchemas schemas,
      JsonApiEndpoint endpoint,
      HandlerMethod handler,
      RequestMethod method,
      MethodParameter body) {
    var use = method == RequestMethod.POST ? Use.CREATE_READ : Use.TYPED_PATCH;
    var description = schemas.resolve(ResolvableType.forMethodParameter(body), use);
    if (use == Use.TYPED_PATCH) {
      var target = handler.getMethodAnnotation(JsonApiPatchTarget.class);
      if (target == null || !description.resourceType().equals(target.value()))
        throw new UnsupportedOperationException("Missing or mismatched PATCH target");
    }
    return schemas.request(description, body, endpoint.allowClientGeneratedIds());
  }

  private Stream<io.swagger.v3.oas.annotations.responses.ApiResponse> declaredResponses(
      HandlerMethod handler) {
    var operation = handler.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
    var responses = responseService.getApiResponses(handler.getMethod()).stream();
    if (handler.getMethod().getDeclaringClass() != handler.getBeanType())
      responses =
          Stream.concat(
              responses,
              AnnotatedElementUtils.findMergedRepeatableAnnotations(
                  handler.getBeanType(), io.swagger.v3.oas.annotations.responses.ApiResponse.class)
                  .stream());
    return operation == null
        ? responses
        : Stream.concat(responses, Arrays.stream(operation.responses()));
  }

  private void responses(
      ApiResponses responses, HandlerMethod handler, WireSchemas schemas, boolean linkage) {
    var declared = ResolvableType.forMethodParameter(handler.getReturnType());
    boolean dynamic = declared.resolve() == ResponseEntity.class;
    var type = dynamic ? declared.getGeneric(0) : declared;
    boolean errors = type.resolve() == JsonApiErrorResponse.class;
    boolean dynamicStatus = prepareDefaultStatus(responses, handler, dynamic, errors);
    for (var entry : responses.entrySet()) {
      var code = entry.getKey();
      var result = entry.getValue();
      if (result.get$ref() != null || code.equals("204")) continue;
      responseContent(result, code, handler, schemas, linkage, type, errors);
    }
    if (dynamicStatus) {
      var ok = Objects.requireNonNull(responses.remove("200"));
      ok.setDescription(
          errors ? "Application error" : "Successful response (status selected by controller)");
      responses.addApiResponse(errors ? "default" : "2XX", ok);
    }
  }

  private void responseContent(
      ApiResponse result,
      String code,
      HandlerMethod handler,
      WireSchemas schemas,
      boolean linkage,
      ResolvableType type,
      boolean errors) {
    var declarations =
        declaredResponses(handler)
            .filter(response -> response.responseCode().equals(code))
            .toList();
    var overrides =
        explicitMedia(
            declarations.stream().flatMap(response -> Arrays.stream(response.content())),
            () -> mediaTypes(handler).getMethodProduces());
    if (errors || code.startsWith("4") || code.startsWith("5")) {
      var source =
          declarations.stream().anyMatch(response -> response.content().length > 0)
              ? type.getType()
              : inferredErrorType(handler, code, result, type);
      if (source != null)
        result.setContent(merge(result.getContent(), source, overrides, schemas::errors));
    } else if (code.startsWith("2")
        && type.resolve() != void.class
        && type.resolve() != Void.class) {
      if (declarations.isEmpty() && !defaultDescription(result, code)) return;
      result.setContent(
          merge(
              result.getContent(),
              type.getType(),
              overrides,
              () -> linkage ? WireSchemas.linkage(type.getType()) : schemas.response(type)));
    }
  }

  private MethodAttributes mediaTypes(HandlerMethod handler) {
    var attributes =
        new MethodAttributes(
            config.getDefaultConsumesMediaType(),
            config.getDefaultProducesMediaType(),
            Locale.getDefault());
    var controller =
        AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), RequestMapping.class);
    if (controller != null) {
      attributes.setClassConsumes(controller.consumes());
      attributes.setClassProduces(controller.produces());
    }
    attributes.calculateConsumesProduces(handler.getMethod());
    return attributes;
  }

  private Set<String> requestOverrides(HandlerMethod handler, MethodParameter body) {
    var operation = handler.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
    var bodies =
        Stream.of(
                body.getParameterAnnotation(RequestBody.class),
                handler.getMethodAnnotation(RequestBody.class),
                operation == null ? null : operation.requestBody())
            .filter(Objects::nonNull)
            .toList();
    var parameter = body.getParameterAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
    var schema = body.getParameterAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
    if (bodies.stream().anyMatch(request -> !request.ref().isBlank())
        || (parameter != null && (!parameter.ref().isBlank() || declaresSchema(parameter.schema())))
        || (schema != null && declaresSchema(schema))) {
      return Set.of(JsonApi.MEDIA_TYPE, "application/json", "*/*");
    }
    var content = bodies.stream().flatMap(request -> Arrays.stream(request.content()));
    if (parameter != null) content = Stream.concat(content, Arrays.stream(parameter.content()));
    return explicitMedia(content, () -> mediaTypes(handler).getMethodConsumes());
  }

  private static Set<String> explicitMedia(
      Stream<io.swagger.v3.oas.annotations.media.Content> content, Supplier<String[]> defaults) {
    var media = new HashSet<String>();
    content
        .filter(entry ->
            AnnotationsUtils.hasSchemaAnnotation(entry.schema())
                || AnnotationsUtils.hasArrayAnnotation(entry.array())
                || entry.schemaProperties().length > 0)
        .forEach(entry -> {
          if (entry.mediaType().isBlank()) Collections.addAll(media, defaults.get());
          else media.add(entry.mediaType());
        });
    return media;
  }

  private static boolean declaresSchema(io.swagger.v3.oas.annotations.media.Schema schema) {
    return schema.implementation() != Void.class
        || !schema.ref().isBlank()
        || !schema.type().isBlank()
        || schema.types().length > 0
        || schema.oneOf().length > 0;
  }

  private static void publishSchemas(Components target, Components staged) {
    if (staged.getSchemas() == null) return;
    staged
        .getSchemas()
        .forEach((name, schema) -> {
          if (target.getSchemas() == null || !target.getSchemas().containsKey(name))
            target.addSchemas(name, schema);
        });
  }

  private boolean prepareDefaultStatus(
      ApiResponses responses, HandlerMethod handler, boolean dynamic, boolean errors) {
    var status =
        responseService.evaluateResponseStatus(handler.getMethod(), handler.getBeanType(), true);
    if (status != null) return false;
    // Springdoc omits its default success when an application documents only an error.
    boolean missingSuccess =
        !errors && responses.keySet().stream().noneMatch(code -> code.startsWith("2"));
    if (missingSuccess) {
      responses.addApiResponse("200", new ApiResponse().description("OK"));
      return dynamic;
    }
    var ok = responses.get("200");
    return dynamic
        && ok != null
        && !responses.containsKey(errors ? "default" : "2XX")
        && declaredResponses(handler).noneMatch(response -> response.responseCode().equals("200"))
        && defaultResponse(
            ok,
            mediaTypes(handler).getMethodProduces(),
            handler.getReturnType().getGenericParameterType());
  }

  private boolean defaultResponse(ApiResponse response, String[] produces, Type type) {
    var expected = new ApiResponse();
    GenericResponseService.setDescription("200", expected);
    expected.setContent(
        responseService.buildContent(new Components(), new Annotation[0], produces, null, type));
    var mapper = Json31.mapper();
    return mapper.valueToTree(expected).equals(mapper.valueToTree(response));
  }

  private static boolean defaultDescription(ApiResponse response, String code) {
    var expected = new ApiResponse();
    GenericResponseService.setDescription(code, expected);
    return Objects.equals(response.getDescription(), expected.getDescription());
  }

  private @Nullable Type inferredErrorType(
      HandlerMethod handler, String code, ApiResponse response, ResolvableType type) {
    if (response.getContent() == null) return type.getType();
    boolean errorHandler = type.resolve() == JsonApiErrorResponse.class;
    var attributes = mediaTypes(handler);
    var produces =
        errorHandler
            ? attributes.getMethodProduces()
            : new String[] {config.getDefaultProducesMediaType()};
    var expectedContent =
        responseService.buildContent(
            new Components(), new Annotation[0], produces, null, JsonApiErrorResponse.class);
    var mapper = Json31.mapper();
    if (!mapper.valueToTree(expectedContent).equals(mapper.valueToTree(response.getContent())))
      return errorHandler ? null : type.getType();
    // A customizer can add the same DTO reference at a different status. Check the original
    // handler or exception-handler response in isolation before converting it.
    var inferred = responseService.build(new Components(), handler, new Operation(), attributes);
    var original = errorHandler ? inferred.get(code) : attributes.getGenericMapResponse().get(code);
    return original != null
            && mapper
                .valueToTree(original.getContent())
                .equals(mapper.valueToTree(response.getContent()))
        ? JsonApiErrorResponse.class
        : null;
  }

  private static void protocolErrors(
      ApiResponses responses,
      WireSchemas schemas,
      JsonApiEndpoint endpoint,
      RequestMethod method,
      boolean hasBody) {
    boolean linkage = endpoint.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    // All matched requests pass through query parsing and Accept negotiation.
    var statuses = EnumSet.of(HttpStatus.BAD_REQUEST, HttpStatus.NOT_ACCEPTABLE);
    if (hasBody) statuses.add(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    if (!linkage && method == RequestMethod.PATCH) statuses.add(HttpStatus.CONFLICT);
    if (!linkage && method == RequestMethod.POST && !endpoint.allowClientGeneratedIds())
      statuses.add(HttpStatus.FORBIDDEN);
    for (var status : statuses) {
      var media = new MediaType().schema(schemas.errors());
      var content = new Content().addMediaType(JsonApi.MEDIA_TYPE, media);
      responses.putIfAbsent(
          Integer.toString(status.value()),
          new ApiResponse().description(status.getReasonPhrase()).content(content));
    }
  }

  // A vendor example may sit beside Springdoc's default JSON entry. Replace only
  // inferred schemas, retaining media metadata and any other explicit representations.
  private static Content merge(
      @Nullable Content existing, Type type, Set<String> overrides, Supplier<Schema<?>> wire) {
    var content = new Content();
    if (existing != null) content.putAll(existing);
    var media = content.get(JsonApi.MEDIA_TYPE);
    for (String key : List.of("application/json", "*/*")) {
      var candidate = content.get(key);
      if (overrides.contains(key) || candidate == null || !generated(candidate.getSchema(), type))
        continue;
      content.remove(key);
      if (media == null) media = candidate;
    }
    if (media == null && content.isEmpty()) media = new MediaType();
    if (media != null
        && !overrides.contains(JsonApi.MEDIA_TYPE)
        && generated(media.getSchema(), type))
      content.addMediaType(JsonApi.MEDIA_TYPE, media.schema(wire.get()));
    return content;
  }

  private static boolean generated(@Nullable Schema<?> schema, Type type) {
    if (schema == null) return true;
    var original =
        SpringDocAnnotationsUtils.extractSchema(
            new Components(), type, null, null, SpecVersion.V31);
    var mapper = Json31.mapper();
    return mapper.valueToTree(schema).equals(mapper.valueToTree(original));
  }

  private static void queryParameters(
      Operation operation, HandlerMethod handler, WireSchemas schemas) {
    var parameters = new ArrayList<Parameter>();
    if (operation.getParameters() != null) parameters.addAll(operation.getParameters());
    for (var parameter : handler.getMethodParameters()) {
      boolean query = parameter.hasParameterAnnotation(JsonApiQueryParams.class);
      if (!query && parameter.getParameterType() != JsonApiRequestContext.class) continue;
      parameters.removeIf(generatedParameter ->
          "query".equals(generatedParameter.getIn())
              && parameter.getParameter().getName().equals(generatedParameter.getName())
              && generatedParameter.getSchema() != null
              && ("#/components/schemas/" + parameter.getParameterType().getSimpleName())
                  .equals(generatedParameter.getSchema().get$ref())
              && generatedParameter.getDescription() == null
              && generatedParameter.getExample() == null
              && generatedParameter.getExamples() == null);
      if (query) schemas.query(parameters, parameter);
    }
    operation.setParameters(parameters.isEmpty() ? null : parameters);
  }

  private static Operation skip(Operation operation, HandlerMethod handler, String reason) {
    LOGGER.log(
        System.Logger.Level.WARNING,
        () -> "Skipping JSON:API schema for " + handler.getShortLogMessage() + ": " + reason);
    return operation;
  }
}
