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
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import jakarta.validation.Validator;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Supplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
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
            .filter(parameter -> parameter.hasParameterAnnotation(RequestBody.class))
            .findFirst()
            .orElse(null);
    boolean linkage = endpoint.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    if (!supported(mapping.method(), body, linkage))
      return skip(operation, handler, "Unsupported method or request body");
    var schemas = new WireSchemas(runtime, policy, validator, components);
    try {
      var method = mapping.method()[0];
      var request = operation.getRequestBody();
      if (body != null && request != null && request.get$ref() == null) {
        var type = body.getGenericParameterType();
        request.setContent(
            merge(
                request.getContent(),
                type,
                () ->
                    linkage
                        ? WireSchemas.linkage(type)
                        : input(schemas, endpoint, handler, method, body)));
      }
      responses(operation.getResponses(), handler, schemas, linkage);
      protocolErrors(
          operation.getResponses(), schemas, linkage, method, endpoint.allowClientGeneratedIds());
      removeSynthetic(operation, handler, schemas.notes);
      if (!schemas.notes.isEmpty())
        LOGGER.log(
            System.Logger.Level.DEBUG,
            () ->
                "JSON:API schema for "
                    + handler.getShortLogMessage()
                    + ": "
                    + String.join(", ", schemas.notes));
      return operation;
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
    if (body == null) return methods.length == 1 && methods[0] == RequestMethod.GET;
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

  private boolean declaresOk(HandlerMethod handler) {
    var operation = handler.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
    return responseService.getApiResponses(handler.getMethod()).stream()
            .anyMatch(response -> response.responseCode().equals("200"))
        || (operation != null
            && Arrays.stream(operation.responses())
                .anyMatch(response -> response.responseCode().equals("200")));
  }

  private void responses(
      ApiResponses responses, HandlerMethod handler, WireSchemas schemas, boolean linkage) {
    var declared = ResolvableType.forMethodParameter(handler.getReturnType());
    boolean dynamic = declared.resolve() == ResponseEntity.class;
    var type = dynamic ? declared.getGeneric(0) : declared;
    boolean errors = type.resolve() == JsonApiErrorResponse.class;
    applyDefaultStatus(responses, handler, dynamic, errors);
    for (var entry : responses.entrySet()) {
      var code = entry.getKey();
      var result = entry.getValue();
      if (result.get$ref() != null || code.equals("204")) continue;
      if (errors || code.startsWith("4") || code.startsWith("5")) {
        result.setContent(merge(result.getContent(), type.getType(), schemas::errors));
      } else if (code.startsWith("2")
          && type.resolve() != void.class
          && type.resolve() != Void.class) {
        result.setContent(
            merge(
                result.getContent(),
                type.getType(),
                () -> linkage ? WireSchemas.linkage(type.getType()) : schemas.response(type)));
      }
    }
  }

  private void applyDefaultStatus(
      ApiResponses responses, HandlerMethod handler, boolean dynamic, boolean errors) {
    var status =
        responseService.evaluateResponseStatus(handler.getMethod(), handler.getBeanType(), true);
    if (status != null) return;
    // Springdoc omits its default success when an application documents only an error.
    if (!errors && responses.keySet().stream().noneMatch(code -> code.startsWith("2")))
      responses.addApiResponse("200", new ApiResponse().description("OK"));
    if (dynamic && responses.containsKey("200") && !declaresOk(handler)) {
      var result = Objects.requireNonNull(responses.remove("200"));
      result.setDescription(
          errors ? "Application error" : "Successful response (status selected by controller)");
      responses.addApiResponse(errors ? "default" : "2XX", result);
    }
  }

  private static void protocolErrors(
      ApiResponses responses,
      WireSchemas schemas,
      boolean linkage,
      RequestMethod method,
      boolean allowId) {
    // All matched requests pass through query parsing and Accept negotiation.
    var statuses = EnumSet.of(HttpStatus.BAD_REQUEST, HttpStatus.NOT_ACCEPTABLE);
    if (method != RequestMethod.GET) statuses.add(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    if (!linkage && method == RequestMethod.PATCH) statuses.add(HttpStatus.CONFLICT);
    if (!linkage && method == RequestMethod.POST && !allowId) statuses.add(HttpStatus.FORBIDDEN);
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
  private static Content merge(@Nullable Content existing, Type type, Supplier<Schema<?>> wire) {
    var content = new Content();
    if (existing != null) content.putAll(existing);
    var media = content.get(JsonApi.MEDIA_TYPE);
    for (String key : List.of("application/json", "*/*")) {
      var candidate = content.get(key);
      if (candidate == null || !generated(candidate.getSchema(), type)) continue;
      content.remove(key);
      if (media == null) media = candidate;
    }
    if (media == null && content.isEmpty()) media = new MediaType();
    if (media != null && generated(media.getSchema(), type))
      content.addMediaType(JsonApi.MEDIA_TYPE, media.schema(wire.get()));
    return content;
  }

  private static boolean generated(@Nullable Schema<?> schema, Type type) {
    if (schema == null || "#/components/schemas/JsonApiErrorResponse".equals(schema.get$ref()))
      return true;
    var original =
        SpringDocAnnotationsUtils.extractSchema(
            new Components(), type, null, null, SpecVersion.V31);
    var mapper = Json31.mapper();
    return mapper.valueToTree(schema).equals(mapper.valueToTree(original));
  }

  private static void removeSynthetic(
      Operation operation, HandlerMethod handler, Set<String> notes) {
    if (operation.getParameters() == null) return;
    var parameters = new ArrayList<>(operation.getParameters());
    for (var parameter : handler.getMethodParameters()) {
      boolean query = parameter.hasParameterAnnotation(JsonApiQueryParams.class);
      if (!query && parameter.getParameterType() != JsonApiRequestContext.class) continue;
      if (query) notes.add("Typed query parameters require application documentation");
      parameters.removeIf(generatedParameter ->
          "query".equals(generatedParameter.getIn())
              && parameter.getParameter().getName().equals(generatedParameter.getName())
              && generatedParameter.getSchema() != null
              && ("#/components/schemas/" + parameter.getParameterType().getSimpleName())
                  .equals(generatedParameter.getSchema().get$ref())
              && generatedParameter.getDescription() == null
              && generatedParameter.getExample() == null
              && generatedParameter.getExamples() == null);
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
