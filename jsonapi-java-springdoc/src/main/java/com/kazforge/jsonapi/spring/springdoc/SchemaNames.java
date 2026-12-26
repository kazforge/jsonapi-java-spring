package com.kazforge.jsonapi.spring.springdoc;

import static com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use.RESOURCE_WRITE;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.jackson3.Jackson3JsonApi;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Linkage;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.core.ResolvableType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;

/** Decide ambiguous DTO names from all MVC routes, before Springdoc selects a group. */
record SchemaNames(Set<Class<?>> shortNames) {
  static SchemaNames from(JsonApi runtime, Stream<HandlerMethod> handlers) {
    var types = new HashSet<Class<?>>();
    var responses = new ArrayDeque<Class<?>>();
    handlers
        .filter(JsonApiHandlers::isEndpoint)
        .forEach(handler -> {
          for (var parameter : handler.getMethodParameters()) {
            if (parameter.hasParameterAnnotation(RequestBody.class)) {
              types.add(parameter.getParameterType());
              Collections.addAll(types, Scalars.validationGroups(parameter));
            }
          }
          responses.add(responseModel(handler));
        });
    if (runtime instanceof Jackson3JsonApi jackson) {
      addWriteModels(jackson, responses, types);
    }
    var byName = types.stream().collect(Collectors.groupingBy(Class::getSimpleName));
    return new SchemaNames(
        byName.values().stream()
            .filter(matches -> matches.size() == 1)
            .map(List::getFirst)
            .collect(Collectors.toUnmodifiableSet()));
  }

  private static Class<?> responseModel(HandlerMethod handler) {
    var type = ResolvableType.forMethodParameter(handler.getReturnType());
    if (type.resolve() == ResponseEntity.class) {
      type = type.getGeneric(0);
    }
    var body = WireSchemas.isEnvelope(type) ? type.getGeneric(0) : type;
    var collection = body.as(Iterable.class);
    return collection == ResolvableType.NONE ? body.toClass() : collection.getGeneric(0).toClass();
  }

  private static void addWriteModels(
      Jackson3JsonApi jackson, Deque<Class<?>> responses, Set<Class<?>> types) {
    var visited = new HashSet<Class<?>>();
    while (!responses.isEmpty()) {
      var type = responses.remove();
      if (!visited.add(type)) {
        continue;
      }
      try {
        jackson
            .describe(type, RESOURCE_WRITE)
            .ifPresent(description -> {
              types.add(type);
              description.relationships().stream()
                  .map(Linkage::writeTarget)
                  .filter(Objects::nonNull)
                  .forEach(responses::add);
            });
      } catch (JsonApiMappingException | IllegalArgumentException ignored) {
        // A route without a valid wire mapping does not reserve a response model name.
      }
    }
  }

  String groups(Class<?>[] groups) {
    return Arrays.stream(groups)
        .map(this::typeName)
        .distinct()
        .sorted()
        .collect(Collectors.joining("-"));
  }

  private String typeName(Class<?> type) {
    if (shortNames.contains(type)) {
      return type.getSimpleName();
    }
    return Objects.requireNonNullElse(type.getCanonicalName(), type.getName());
  }

  String component(Class<?> type, String role) {
    return "JsonApi." + typeName(type) + "." + role;
  }
}
