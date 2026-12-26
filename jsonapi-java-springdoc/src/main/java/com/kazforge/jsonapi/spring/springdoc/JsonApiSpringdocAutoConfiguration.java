package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.spring.boot.JsonApiWebMvcAutoConfiguration;
import jakarta.validation.Validator;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;
import org.springframework.util.function.SingletonSupplier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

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
  GlobalOpenApiCustomizer jsonApiPathParameters(
      SpringDocConfigProperties config, ObjectProvider<RequestMappingHandlerMapping> mappings) {
    return new PathParameters(config, mappings);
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
    return new Documents(runtime, validator, config, responseService, names::obtain);
  }
}
