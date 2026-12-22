package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.spring.boot.JsonApiWebMvcAutoConfiguration;
import jakarta.validation.Validator;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;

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
      GenericResponseService responseService) {
    return new Documents(runtime, validator, config, responseService);
  }
}
