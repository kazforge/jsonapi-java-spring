package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.query.JsonApiQueryException;
import com.kazforge.jsonapi.query.QueryDiagnostic;
import com.kazforge.jsonapi.representation.RepresentationSelection;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiNullableResponse;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResponse;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiToOneRelationship;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContext;
import jakarta.servlet.ServletResponse;
import java.io.OutputStream;
import java.io.Writer;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.Nullable;
import org.springframework.core.GenericTypeResolver;
import org.springframework.core.ReactiveAdapterRegistry;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ProblemDetail;
import org.springframework.http.RequestEntity;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** Validates the requested representation before a conventional MVC mutation. */
public final class MutationRepresentation {
  private static final String INCLUDE = "include";
  private static final System.Logger LOGGER =
      System.getLogger(MutationRepresentation.class.getName());

  private MutationRepresentation() {}

  public static void validate(
      JsonApiRequestContext context, HandlerMethod handler, @Nullable JsonApi runtime) {
    HttpMethod method = context.method();
    boolean linkage = context.primaryDataContext() == PrimaryDataContext.RELATIONSHIP;
    if (!(HttpMethod.POST.equals(method)
        || HttpMethod.PATCH.equals(method)
        || (linkage && HttpMethod.DELETE.equals(method)))) {
      return;
    }
    RepresentationSelection selection = context.representationSelection();
    boolean include = !selection.includePaths().isEmpty();
    if (!include && (linkage || selection.fieldsets().isEmpty())) {
      return;
    }
    ResolvableType response =
        ResolvableType.forMethodParameter(
            handler.getReturnType().withContainingClass(handler.getBeanType()));
    ResolvableType body =
        HttpEntity.class.isAssignableFrom(response.toClass())
                && !RequestEntity.class.isAssignableFrom(response.toClass())
            ? response.as(HttpEntity.class).getGeneric(0)
            : response;
    if (linkage) {
      if (!applicationResponse(body, handler) || bindsLinkage(handler)) {
        requireLinkageSelection(selection);
      }
      return;
    }
    // Spring may resolve an unbound variable to its upper bound. Require a real declaration
    // before using that resolution to select either the resource or an application response.
    if (!bound(response.getType(), GenericTypeResolver.getTypeVariableMap(handler.getBeanType()))) {
      throw unsupportedType();
    }
    if (applicationResponse(body, handler)) {
      return;
    }
    if (body.resolve() == void.class || body.resolve() == Void.class) {
      if (include) {
        throw new JsonApiQueryException(
            QueryDiagnostic.DISALLOWED_INCLUDE_PATH, INCLUDE, "This response is bodyless");
      }
      throw new JsonApiQueryException(
          QueryDiagnostic.DISALLOWED_FIELD,
          fieldParameter(selection.fieldsets().keySet().iterator().next()),
          "This response is bodyless");
    }
    if (runtime == null) {
      throw new HttpMessageConversionException(
          "Representation validation requires a JSON:API runtime");
    }
    Type type = resourceType(body);
    try {
      runtime.resources().validateRepresentation(type, selection);
    } catch (JsonApiMappingException failure) {
      String parameter = failure.parameterName();
      if (parameter != null && requestedParameter(failure, parameter, selection)) {
        throw new QueryBindingFailure(failure.diagnostic(), parameter);
      }
      throw configurationFailure(failure);
    } catch (RuntimeException failure) {
      throw configurationFailure(failure);
    }
  }

  public static void requireLinkageSelection(RepresentationSelection selection) {
    if (!selection.includePaths().isEmpty()) {
      throw new JsonApiQueryException(
          QueryDiagnostic.DISALLOWED_INCLUDE_PATH,
          INCLUDE,
          "Conventional relationship binding does not support included resources");
    }
  }

  private static boolean applicationResponse(ResolvableType body, HandlerMethod handler) {
    Class<?> raw = body.toClass();
    return JsonApiDocument.class.isAssignableFrom(raw)
        || raw == JsonApiErrorResponse.class
        || ProblemDetail.class.isAssignableFrom(raw)
        || ErrorResponse.class.isAssignableFrom(raw)
        || (handler.getReturnType().getParameterType() == void.class
            && Arrays.stream(handler.getMethodParameters())
                .map(parameter -> parameter.getParameterType())
                .anyMatch(parameter ->
                    ServletResponse.class.isAssignableFrom(parameter)
                        || OutputStream.class.isAssignableFrom(parameter)
                        || Writer.class.isAssignableFrom(parameter)));
  }

  private static boolean bindsLinkage(HandlerMethod handler) {
    return Arrays.stream(handler.getMethodParameters())
        .filter(parameter -> parameter.hasParameterAnnotation(RequestBody.class))
        .map(ResolvableType::forMethodParameter)
        .anyMatch(type ->
            type.resolve() == JsonApiToOneRelationship.class
                || (type.resolve() == List.class
                    && type.getGeneric(0).resolve() == ResourceIdentifier.class));
  }

  private static Type resourceType(ResolvableType body) {
    boolean nullable = body.resolve() == JsonApiNullableResponse.class;
    ResolvableType value =
        nullable || body.resolve() == JsonApiResponse.class ? body.getGeneric(0) : body;
    if (!nullable && Iterable.class.isAssignableFrom(value.toClass())) {
      value = value.as(Iterable.class).getGeneric(0);
    }
    Class<?> raw = value.toClass();
    if (raw == Object.class
        || raw == Void.class
        || raw.isArray()
        || raw.isPrimitive()
        || CharSequence.class.isAssignableFrom(raw)
        || Iterable.class.isAssignableFrom(raw)
        || HttpEntity.class.isAssignableFrom(raw)
        || raw == JsonApiResponse.class
        || raw == JsonApiNullableResponse.class
        || isAsyncResponse(raw)) {
      throw unsupportedType();
    }
    return concreteType(value);
  }

  private static boolean isAsyncResponse(Class<?> type) {
    return Callable.class.isAssignableFrom(type)
        || CompletionStage.class.isAssignableFrom(type)
        || DeferredResult.class.isAssignableFrom(type)
        || WebAsyncTask.class.isAssignableFrom(type)
        || ResponseBodyEmitter.class.isAssignableFrom(type)
        || StreamingResponseBody.class.isAssignableFrom(type)
        || ReactiveAdapterRegistry.getSharedInstance().getAdapter(type) != null;
  }

  private static boolean bound(Type type, Map<?, Type> bindings) {
    return switch (type) {
      case Class<?> raw -> raw.getTypeParameters().length == 0;
      case ParameterizedType declared ->
          Arrays.stream(declared.getActualTypeArguments()).allMatch(t -> bound(t, bindings));
      case TypeVariable<?> variable ->
          bindings.get(variable) instanceof Type actual
              && actual != variable
              && bound(actual, bindings);
      default -> false;
    };
  }

  private static Type concreteType(ResolvableType type) {
    Type declared = type.getType();
    if (bound(declared, Map.of())) {
      return declared;
    }
    Class<?> raw = type.resolve();
    if (raw == null
        || type.hasUnresolvableGenerics()
        || !(declared instanceof TypeVariable<?> || declared instanceof ParameterizedType)) {
      throw unsupportedType();
    }
    if (raw.getTypeParameters().length == 0) {
      return raw;
    }
    var arguments =
        Arrays.stream(type.getGenerics())
            .map(argument -> ResolvableType.forType(concreteType(argument)))
            .toArray(ResolvableType[]::new);
    return ResolvableType.forClassWithGenerics(raw, arguments).getType();
  }

  private static boolean requestedParameter(
      JsonApiMappingException failure, String parameter, RepresentationSelection selection) {
    return switch (failure.diagnostic()) {
      case INVALID_INCLUDE_PATH, DENIED_RELATIONSHIP_INCLUDE, INCLUDE_DEPTH_EXCEEDED ->
          INCLUDE.equals(parameter) && !selection.includePaths().isEmpty();
      case INVALID_FIELDSET_FIELD, DENIED_FIELDSET_FIELD ->
          selection.fieldsets().keySet().stream()
              .map(MutationRepresentation::fieldParameter)
              .anyMatch(parameter::equals);
      default -> false;
    };
  }

  private static String fieldParameter(String wireType) {
    return "fields[" + wireType + "]";
  }

  private static HttpMessageConversionException unsupportedType() {
    return new HttpMessageConversionException(
        "Unsupported declared JSON:API mutation response type");
  }

  private static HttpMessageConversionException configurationFailure(RuntimeException failure) {
    LOGGER.log(System.Logger.Level.WARNING, "JSON:API representation validation failed", failure);
    return new HttpMessageConversionException(
        "Could not validate JSON:API representation", failure);
  }
}
