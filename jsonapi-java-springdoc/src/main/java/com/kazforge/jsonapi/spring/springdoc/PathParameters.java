package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import io.swagger.v3.core.util.PathUtils;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.PathParameter;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.UriTemplate;

record PathParameters(
    SpringDocConfigProperties config, ObjectProvider<RequestMappingHandlerMapping> mappings)
    implements GlobalOpenApiCustomizer {
  private static final String PARAMETER_REF = "#/components/parameters/";

  @Override
  public void customise(OpenAPI api) {
    if (!config.isOpenapi31() || api.getPaths() == null) {
      return;
    }
    for (var mapping : mappings) {
      mapping
          .getHandlerMethods()
          .forEach((route, handler) -> {
            if (JsonApiHandlers.isEndpoint(handler)) {
              addMissing(api, route);
            }
          });
    }
  }

  private static void addMissing(OpenAPI api, RequestMappingInfo route) {
    for (var pattern : route.getPatternValues()) {
      // Use Springdoc's path key. MVC regex constraints are not URI template expressions.
      var path = PathUtils.parsePath(pattern, new HashMap<>());
      var item = api.getPaths().get(path);
      if (item == null) {
        continue;
      }
      var variables = new UriTemplate(path).getVariableNames();
      var operations = item.readOperationsMap();
      for (var method : route.getMethodsCondition().getMethods()) {
        var operation = operations.get(PathItem.HttpMethod.valueOf(method.name()));
        if (operation == null || variables.isEmpty()) {
          continue;
        }
        var missing = new LinkedHashSet<>(variables);
        removeDeclared(api, missing, item.getParameters());
        removeDeclared(api, missing, operation.getParameters());
        for (var name : missing) {
          operation.addParametersItem(new PathParameter().name(name).schema(new StringSchema()));
        }
      }
    }
  }

  private static void removeDeclared(
      OpenAPI api, Set<String> missing, @Nullable List<Parameter> parameters) {
    if (parameters == null) {
      return;
    }
    for (var parameter : parameters) {
      var declaration = resolve(api.getComponents(), parameter);
      if ("path".equals(declaration.getIn())) {
        missing.remove(declaration.getName());
      }
    }
  }

  static Parameter resolve(Components components, Parameter parameter) {
    var definitions = components.getParameters();
    var visited = new HashSet<String>();
    var current = parameter;
    while (definitions != null && current.get$ref() != null) {
      var reference = current.get$ref();
      if (!reference.startsWith(PARAMETER_REF) || !visited.add(reference)) {
        break;
      }
      current = definitions.getOrDefault(reference.substring(PARAMETER_REF.length()), current);
    }
    return current;
  }
}
