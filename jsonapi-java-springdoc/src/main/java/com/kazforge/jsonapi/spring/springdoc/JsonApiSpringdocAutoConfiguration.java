package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.spring.boot.JsonApiWebMvcAutoConfiguration;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import jakarta.validation.Validator;
import java.util.*;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;
import org.springframework.util.function.SingletonSupplier;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.UriTemplate;

@AutoConfiguration(after = JsonApiWebMvcAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(JsonApi.class)
@ConditionalOnClass(GlobalOperationComponentsCustomizer.class)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", matchIfMissing = true)
final class JsonApiSpringdocAutoConfiguration {
  @Bean
  GlobalOperationComponentsCustomizer jsonApiExceptionResponses(Documents documents) {
    return new Documents.ExceptionResponses(documents);
  }

  @Bean
  Documents jsonApiDocuments(
      JsonApi runtime,
      Validator validator,
      SpringDocConfigProperties config,
      GenericResponseService responseService,
      ObjectProvider<RequestMappingHandlerMapping> mappings) {
    var names =
        SingletonSupplier.of(() ->
            SchemaNames.from(
                runtime,
                mappings.stream()
                    .flatMap(mapping -> mapping.getHandlerMethods().values().stream())));
    var variables = SingletonSupplier.of(() -> pathVariables(mappings));
    return new Documents(
        runtime, validator, config, responseService, names::obtain, variables::obtain);
  }

  private static Map<HandlerMethod, Set<String>> pathVariables(
      ObjectProvider<RequestMappingHandlerMapping> mappings) {
    var variables = new HashMap<HandlerMethod, Set<String>>();
    for (var mapping : mappings) {
      for (var entry : mapping.getHandlerMethods().entrySet()) {
        var handler = entry.getValue();
        if (!JsonApiHandlers.isEndpoint(handler)) {
          continue;
        }
        // Springdoc filters these names to the current path for multi-path handlers.
        var names = variables.computeIfAbsent(handler, ignored -> new LinkedHashSet<>());
        for (var pattern : entry.getKey().getPatternValues()) {
          names.addAll(new UriTemplate(pattern).getVariableNames());
        }
      }
    }
    return variables;
  }
}
