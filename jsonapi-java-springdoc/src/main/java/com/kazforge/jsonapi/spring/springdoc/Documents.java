package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use;
import com.kazforge.jsonapi.query.QueryDiagnostic;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.JsonApiPatchTarget;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import com.kazforge.jsonapi.spring.webmvc.internal.LinkageBody;
import com.kazforge.jsonapi.spring.webmvc.internal.ProtocolError;
import com.kazforge.jsonapi.spring.webmvc.request.*;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.ModelCopy;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponses;
import jakarta.validation.Validator;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.models.MethodAttributes;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;

record Documents(
    JsonApi runtime,
    Validator validator,
    SpringDocConfigProperties config,
    GenericResponseService responseService,
    Supplier<SchemaNames> names)
    implements GlobalOperationComponentsCustomizer {
  private static final System.Logger LOGGER = System.getLogger(Documents.class.getName());

  @Override
  public Operation customize(Operation operation, HandlerMethod handler) {
    return operation;
  }

  @Override
  public Operation customize(Operation operation, Components components, HandlerMethod handler) {
    return project(operation, components, handler, false);
  }

  private Operation project(
      Operation operation, Components components, HandlerMethod handler, boolean errorBodies) {
    var endpoint = JsonApiHandlers.findEndpoint(handler);
    if (endpoint == null || !config.isOpenapi31()) {
      return operation;
    }
    var mapping = handler.getMethodAnnotation(RequestMapping.class);
    if (mapping == null || mapping.method().length == 0) {
      return skip(operation, handler, "Unresolved HTTP method");
    }
    var body =
        Arrays.stream(handler.getMethodParameters())
            .filter(parameter ->
                parameter.hasParameterAnnotation(
                    org.springframework.web.bind.annotation.RequestBody.class))
            .findFirst()
            .orElse(null);
    boolean linkage = endpoint.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    if (!supported(mapping.method(), body, linkage)) {
      return skip(operation, handler, "Unsupported method or request body");
    }
    try {
      var staged = ModelCopy.deepCopy(operation);
      var schemas = new WireSchemas(runtime, validator, components, names.get());
      var method = mapping.method()[0];
      var unsupportedReason =
          projectBodies(staged, handler, schemas, endpoint, method, body, errorBodies);
      if (errorBodies) {
        schemas.publish();
        return staged;
      }
      if (unsupportedReason == null) {
        protocolErrors(staged.getResponses(), schemas, endpoint, method, body != null);
      } else {
        // Keep known response queries even when Core cannot describe the request.
        staged.setRequestBody(operation.getRequestBody());
        staged.setResponses(operation.getResponses());
        schemas = schemas.queriesOnly();
      }
      queryParameters(staged, handler, schemas);
      var notes = schemas.notes;
      if (!notes.isEmpty()) {
        LOGGER.log(
            System.Logger.Level.DEBUG,
            () ->
                "JSON:API schema for "
                    + handler.getShortLogMessage()
                    + ": "
                    + String.join(", ", notes));
      }
      schemas.publish();
      return unsupportedReason == null ? staged : skip(staged, handler, unsupportedReason);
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
    if (body == null) {
      return methods.length == 1
          && (methods[0] == RequestMethod.GET || methods[0] == RequestMethod.DELETE);
    }
    if (linkage) {
      return Arrays.stream(methods)
          .allMatch(method ->
              LinkageBody.supports(
                  HttpMethod.valueOf(method.name()), body.getGenericParameterType()));
    }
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
      if (target == null || !description.resourceType().equals(target.value())) {
        throw new UnsupportedOperationException("Missing or mismatched PATCH target");
      }
    }
    return schemas.request(description, body, endpoint.allowClientGeneratedIds());
  }

  private Stream<ApiResponse> declaredResponses(HandlerMethod handler) {
    var operation = handler.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
    var responses = responseService.getApiResponses(handler.getMethod()).stream();
    if (handler.getMethod().getDeclaringClass() != handler.getBeanType()) {
      responses =
          Stream.concat(
              responses,
              AnnotatedElementUtils.findMergedRepeatableAnnotations(
                  handler.getBeanType(), ApiResponse.class)
                  .stream());
    }
    return operation == null
        ? responses
        : Stream.concat(responses, Arrays.stream(operation.responses()));
  }

  // A copied exception response and an application replacement can have identical DTO
  // references. Translate inferred bodies before application customizers make that choice.
  record ExceptionResponses(Documents documents)
      implements GlobalOperationComponentsCustomizer, PriorityOrdered {
    @Override
    public int getOrder() {
      return HIGHEST_PRECEDENCE;
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handler) {
      return operation;
    }

    @Override
    public Operation customize(Operation operation, Components components, HandlerMethod handler) {
      if (operation.getResponses() == null
          || operation.getResponses().entrySet().stream().noneMatch(Documents::errorBody)) {
        return operation;
      }
      return documents.project(operation, components, handler, true);
    }
  }

  private static boolean errorBody(
      Map.Entry<String, io.swagger.v3.oas.models.responses.ApiResponse> entry) {
    return errorStatus(entry.getKey()) && entry.getValue().getContent() != null;
  }

  private static boolean errorStatus(String code) {
    return code.startsWith("4") || code.startsWith("5");
  }

  private @Nullable String projectBodies(
      Operation staged,
      HandlerMethod handler,
      WireSchemas schemas,
      JsonApiEndpoint endpoint,
      RequestMethod method,
      @Nullable MethodParameter body,
      boolean errorBodies) {
    boolean linkage = endpoint.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    var attributes = mediaTypes(handler);
    try {
      responses(staged.getResponses(), handler, schemas, linkage, attributes, errorBodies);
      var request = staged.getRequestBody();
      if (!errorBodies && body != null && request != null && request.get$ref() == null) {
        var type = body.getGenericParameterType();
        request.setContent(
            merge(
                request.getContent(),
                type,
                requestOverrides(handler, body, attributes),
                () ->
                    linkage
                        ? schemas.linkage(type)
                        : input(schemas, endpoint, handler, method, body)));
      }
      return null;
    } catch (UnsupportedOperationException | JsonApiMappingException ex) {
      if (errorBodies) {
        throw ex;
      }
      return Objects.requireNonNullElse(ex.getMessage(), "Unsupported JSON:API mapping");
    }
  }

  private void responses(
      ApiResponses responses,
      HandlerMethod handler,
      WireSchemas schemas,
      boolean linkage,
      MethodAttributes attributes,
      boolean errorBodies) {
    var declared = ResolvableType.forMethodParameter(handler.getReturnType());
    boolean dynamic = declared.resolve() == ResponseEntity.class;
    var type = dynamic ? declared.getGeneric(0) : declared;
    boolean errors = type.resolve() == JsonApiErrorResponse.class;
    var declarations =
        declaredResponses(handler).collect(Collectors.groupingBy(ApiResponse::responseCode));
    // Springdoc supplies the exception type and the default status for dynamic responses.
    if (errorBodies) {
      responseService.build(new Components(), handler, new Operation(), attributes);
    } else {
      prepareStatus(
          handler, responses, attributes, dynamic && !declarations.containsKey("200"), errors);
    }
    var body = responseBody(schemas, type, responses, linkage, errorBodies || errors);
    var produces = attributes.getMethodProduces();
    for (var entry : responses.entrySet()) {
      if (errorBody(entry) != errorBodies) {
        continue;
      }
      var code = entry.getKey();
      var result = entry.getValue();
      var annotations = declarations.getOrDefault(code, List.of());
      boolean error = errors || errorStatus(code);
      var source = inferredType(entry, type, error, annotations.isEmpty(), attributes);
      if (source != null) {
        var overrides =
            explicitMedia(
                annotations.stream().flatMap(response -> Arrays.stream(response.content())),
                produces);
        result.setContent(
            merge(result.getContent(), source, overrides, error ? schemas::errors : body));
      }
    }
  }

  private void prepareStatus(
      HandlerMethod handler,
      ApiResponses responses,
      MethodAttributes attributes,
      boolean dynamic,
      boolean errors) {
    if (responseService.evaluateResponseStatus(handler.getMethod(), handler.getBeanType(), true)
        != null) {
      return;
    }
    // Springdoc omits the default success when only errors are declared.
    boolean missing =
        !errors && responses.keySet().stream().noneMatch(code -> code.startsWith("2"));
    if (missing) {
      responses.addApiResponse(
          "200", new io.swagger.v3.oas.models.responses.ApiResponse().description("OK"));
    }
    var range = errors ? "default" : "2XX";
    var ok = responses.get("200");
    if (!dynamic || ok == null || responses.containsKey(range)) {
      return;
    }
    if (!missing) {
      var inferred = responseService.build(new Components(), handler, new Operation(), attributes);
      if (!same(ok, inferred.get("200"))) {
        return;
      }
    }
    responses.remove("200");
    ok.setDescription(
        errors ? "Application error" : "Successful response (status selected by controller)");
    responses.addApiResponse(range, ok);
  }

  private static Supplier<Schema<?>> responseBody(
      WireSchemas schemas,
      ResolvableType type,
      ApiResponses responses,
      boolean linkage,
      boolean errorsOnly) {
    if (errorsOnly || responses.keySet().stream().noneMatch(code -> successBody(code, type))) {
      return schemas::errors;
    }
    if (linkage) {
      return () -> schemas.linkage(type.getType());
    }
    try {
      return schemas.response(type);
    } catch (UnsupportedOperationException | JsonApiMappingException ex) {
      // Missing query metadata matters only if merge needs an inferred response schema.
      return () -> {
        throw ex;
      };
    }
  }

  private static boolean successBody(String code, ResolvableType type) {
    return code.startsWith("2")
        && !code.equals("204")
        && type.resolve() != void.class
        && type.resolve() != Void.class;
  }

  // Return the type whose inferred schema may be translated, or null for an application-owned body.
  private static @Nullable Type inferredType(
      Map.Entry<String, io.swagger.v3.oas.models.responses.ApiResponse> entry,
      ResolvableType type,
      boolean error,
      boolean undeclared,
      MethodAttributes attributes) {
    var code = entry.getKey();
    var result = entry.getValue();
    if (result.get$ref() != null || code.equals("204")) {
      return null;
    }
    var content = result.getContent();
    if (error) {
      return attributes.getGenericMapResponse().containsKey(code)
          ? JsonApiErrorResponse.class
          : type.getType();
    }
    if (!successBody(code, type)) {
      return null;
    }
    // A new success description alone leaves the inferred body intact.
    if (undeclared && content != null && customMedia(content, attributes.getMethodProduces())) {
      return null;
    }
    return type.getType();
  }

  private static boolean customMedia(Content content, String[] produces) {
    return content.entrySet().stream()
        .anyMatch(entry ->
            entry.getValue().getSchema() != null
                && !Arrays.asList(produces).contains(entry.getKey()));
  }

  private static boolean same(@Nullable Object left, @Nullable Object right) {
    var mapper = Json31.mapper();
    return mapper.valueToTree(left).equals(mapper.valueToTree(right));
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

  private static Set<String> requestOverrides(
      HandlerMethod handler, MethodParameter body, MethodAttributes attributes) {
    var operation = handler.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
    var bodies =
        Stream.of(
                body.getParameterAnnotation(RequestBody.class),
                handler.getMethodAnnotation(RequestBody.class),
                operation == null ? null : operation.requestBody())
            .filter(Objects::nonNull)
            .toList();
    var parameter = body.getParameterAnnotation(Parameter.class);
    var schema = body.getParameterAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
    if (bodies.stream().anyMatch(request -> !request.ref().isBlank())
        || (parameter != null
            && (!parameter.ref().isBlank() || Scalars.replacesSchema(parameter.schema())))
        || Scalars.replacesSchema(schema)) {
      return Set.of(JsonApi.MEDIA_TYPE, "application/json", "*/*");
    }
    var content = bodies.stream().flatMap(request -> Arrays.stream(request.content()));
    if (parameter != null) {
      content = Stream.concat(content, Arrays.stream(parameter.content()));
    }
    return explicitMedia(content, attributes.getMethodConsumes());
  }

  private static Set<String> explicitMedia(
      Stream<io.swagger.v3.oas.annotations.media.Content> content, String[] defaults) {
    var media = new HashSet<String>();
    content
        .filter(entry ->
            AnnotationsUtils.hasSchemaAnnotation(entry.schema())
                || AnnotationsUtils.hasArrayAnnotation(entry.array())
                || entry.schemaProperties().length > 0)
        .forEach(entry -> {
          if (entry.mediaType().isBlank()) {
            Collections.addAll(media, defaults);
          } else {
            media.add(entry.mediaType());
          }
        });
    return media;
  }

  private void protocolErrors(
      ApiResponses responses,
      WireSchemas schemas,
      JsonApiEndpoint endpoint,
      RequestMethod method,
      boolean hasBody) {
    boolean linkage = endpoint.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    // All matched requests pass through query parsing and Accept negotiation.
    var errors = EnumSet.of(ProtocolError.INVALID_QUERY_PARAMETER, ProtocolError.NOT_ACCEPTABLE);
    if (hasBody) {
      errors.add(ProtocolError.UNSUPPORTED_MEDIA_TYPE);
    }
    if (!linkage && method == RequestMethod.PATCH) {
      errors.add(ProtocolError.ENDPOINT_IDENTITY_MISMATCH);
    }
    if (!linkage && method == RequestMethod.POST && !endpoint.allowClientGeneratedIds()) {
      errors.add(ProtocolError.CLIENT_GENERATED_ID_NOT_ALLOWED);
    }
    for (var error : errors) {
      var status = error.status();
      responses.computeIfAbsent(
          Integer.toString(status.value()),
          code -> {
            var example =
                error == ProtocolError.INVALID_QUERY_PARAMETER
                    ? ProtocolError.invalidQuery(QueryDiagnostic.INVALID_INCLUDE_SYNTAX, "include")
                    : error.error();
            var document = runtime.documents().write(JsonApiDocument.withError(example));
            var media =
                new MediaType()
                    .schema(schemas.errors())
                    .example(Json31.mapper().readTree(document));
            return new io.swagger.v3.oas.models.responses.ApiResponse()
                .description(status.getReasonPhrase())
                .content(new Content().addMediaType(JsonApi.MEDIA_TYPE, media));
          });
    }
  }

  // A vendor example may sit beside Springdoc's default JSON entry. Replace only
  // inferred schemas, retaining media metadata and any other explicit representations.
  private static Content merge(
      @Nullable Content existing, Type type, Set<String> overrides, Supplier<Schema<?>> wire) {
    var content = existing == null ? new Content() : existing;
    var media = content.get(JsonApi.MEDIA_TYPE);
    if (media != null
        && !overrides.contains(JsonApi.MEDIA_TYPE)
        && generated(media.getSchema(), type)) {
      media.setSchema(wire.get());
    }
    for (String key : List.of("application/json", "*/*")) {
      var candidate = content.get(key);
      if (overrides.contains(key) || candidate == null || !generated(candidate.getSchema(), type)) {
        continue;
      }
      content.remove(key);
      if (media == null) {
        media = candidate.schema(wire.get());
        content.addMediaType(JsonApi.MEDIA_TYPE, media);
      } else {
        inheritMetadata(media, candidate);
      }
    }
    if (content.isEmpty() && !overrides.contains(JsonApi.MEDIA_TYPE)) {
      content.addMediaType(JsonApi.MEDIA_TYPE, new MediaType().schema(wire.get()));
    }
    return content;
  }

  private static void inheritMetadata(MediaType vendor, MediaType fallback) {
    // OpenAPI permits either a single example or named examples.
    if (!vendor.getExampleSetFlag()) {
      vendor.setExamples(mergeMissing(vendor.getExamples(), fallback.getExamples()));
      if (vendor.getExamples() == null && fallback.getExampleSetFlag()) {
        vendor.setExample(fallback.getExample());
      }
    }
    vendor.setEncoding(mergeMissing(vendor.getEncoding(), fallback.getEncoding()));
    vendor.setExtensions(mergeMissing(vendor.getExtensions(), fallback.getExtensions()));
  }

  private static <T> @Nullable Map<String, T> mergeMissing(
      @Nullable Map<String, T> vendor, @Nullable Map<String, T> fallback) {
    if (fallback == null) {
      return vendor;
    }
    if (vendor == null) {
      return fallback;
    }
    var merged = new LinkedHashMap<>(fallback);
    merged.putAll(vendor);
    return merged;
  }

  private static boolean generated(@Nullable Schema<?> schema, Type type) {
    if (schema == null) {
      return true;
    }
    var original =
        SpringDocAnnotationsUtils.extractSchema(
            new Components(), type, null, null, SpecVersion.V31);
    return same(schema, original);
  }

  private static void queryParameters(
      Operation operation, HandlerMethod handler, WireSchemas schemas) {
    var hidden = hiddenQueries(handler);
    var parameters = new ArrayList<io.swagger.v3.oas.models.parameters.Parameter>();
    if (operation.getParameters() != null) {
      parameters.addAll(operation.getParameters());
    }
    for (var parameter : handler.getMethodParameters()) {
      boolean query = parameter.hasParameterAnnotation(JsonApiQueryParams.class);
      if (!query && parameter.getParameterType() != JsonApiRequestContext.class) {
        continue;
      }
      parameters.removeIf(generatedParameter ->
          "query".equals(generatedParameter.getIn())
              && parameter.getParameter().getName().equals(generatedParameter.getName())
              && generatedParameter.getSchema() != null
              && ("#/components/schemas/" + parameter.getParameterType().getSimpleName())
                  .equals(generatedParameter.getSchema().get$ref())
              && generatedParameter.getDescription() == null
              && generatedParameter.getExample() == null
              && generatedParameter.getExamples() == null);
      if (query) {
        schemas.query(parameters, parameter, hidden);
      } else {
        schemas.addSort(parameter);
      }
    }
    schemas.standardQueries(parameters, hidden);
    operation.setParameters(parameters.isEmpty() ? null : parameters);
  }

  private static Set<String> hiddenQueries(HandlerMethod handler) {
    var declared =
        AnnotatedElementUtils.findMergedRepeatableAnnotations(handler.getMethod(), Parameter.class)
            .stream();
    var operation = handler.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
    if (operation != null) {
      declared = Stream.concat(declared, Arrays.stream(operation.parameters()));
    }
    return declared
        .filter(Parameter::hidden)
        .filter(p -> p.in() == ParameterIn.QUERY || p.in() == ParameterIn.DEFAULT)
        .map(Parameter::name)
        .collect(Collectors.toSet());
  }

  private static Operation skip(Operation operation, HandlerMethod handler, String reason) {
    LOGGER.log(
        System.Logger.Level.WARNING,
        () -> "Skipping JSON:API schema for " + handler.getShortLogMessage() + ": " + reason);
    return operation;
  }
}
