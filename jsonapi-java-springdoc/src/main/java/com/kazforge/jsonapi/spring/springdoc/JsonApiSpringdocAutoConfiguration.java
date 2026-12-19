package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.representation.RepresentationPolicy;
import com.kazforge.jsonapi.spring.boot.JsonApiWebMvcAutoConfiguration;
import jakarta.validation.Validator;
import org.jspecify.annotations.NullMarked;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = JsonApiWebMvcAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(JsonApi.class)
@ConditionalOnClass(GlobalOperationComponentsCustomizer.class)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", matchIfMissing = true)
@NullMarked
final class JsonApiSpringdocAutoConfiguration {
  @Bean
  GlobalOperationComponentsCustomizer jsonApiDocuments(
      JsonApi runtime,
      Validator validator,
      ObjectProvider<RepresentationPolicy> policy,
      SpringDocConfigProperties config,
      GenericResponseService responseService) {
    return new Documents(
        runtime,
        validator,
        policy.getIfAvailable(RepresentationPolicy::defaults),
        config,
        responseService);
  }
}
