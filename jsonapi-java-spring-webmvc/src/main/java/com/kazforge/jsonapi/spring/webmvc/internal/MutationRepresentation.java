package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.query.JsonApiQueryException;
import com.kazforge.jsonapi.query.QueryDiagnostic;
import com.kazforge.jsonapi.representation.RepresentationSelection;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiNullableResponse;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResponse;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContext;
import jakarta.servlet.ServletResponse;
import java.io.OutputStream;
import java.io.Writer;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.core.GenericTypeResolver;
import org.springframework.core.MethodParameter;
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
    if (linkage) {
      validateLinkage(selection, handler, method);
      return;
    }
    validateResource(selection, handler, runtime);
  }

  private static void validateLinkage(
      RepresentationSelection selection, HandlerMethod handler, HttpMethod method) {
    ResolvableType response =
        ResolvableType.forMethodParameter(
            handler.getReturnType().withContainingClass(handler.getBeanType()));
    ResolvableType body =
        httpEntity(response.toClass()) ? response.as(HttpEntity.class).getGeneric(0) : response;
    if (!applicationResponse(body, handler) || bindsLinkage(handler, method)) {
      requireLinkageSelection(selection);
    }
  }

  private static void validateResource(
      RepresentationSelection selection, HandlerMethod handler, @Nullable JsonApi runtime) {
    Type declared = declaredResponseBody(handler);
    ResolvableType body = ResolvableType.forType(declared);
    if (applicationResponse(body, handler)) {
      return;
    }
    if (body.resolve() == void.class || body.resolve() == Void.class) {
      if (!selection.includePaths().isEmpty()) {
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
    Type type = resourceType(declared);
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
                .map(MethodParameter::getParameterType)
                .anyMatch(parameter ->
                    ServletResponse.class.isAssignableFrom(parameter)
                        || OutputStream.class.isAssignableFrom(parameter)
                        || Writer.class.isAssignableFrom(parameter)));
  }

  private static boolean bindsLinkage(HandlerMethod handler, HttpMethod method) {
    return Arrays.stream(handler.getMethodParameters())
        .map(parameter -> linkageBodyType(parameter.withContainingClass(handler.getBeanType())))
        .anyMatch(type -> LinkageBody.supports(method, type));
  }

  private static @Nullable Type linkageBodyType(MethodParameter parameter) {
    Class<?> parameterType = parameter.getParameterType();
    Type type;
    if (parameter.hasParameterAnnotation(RequestBody.class)) {
      type = parameter.nestedIfOptional().getNestedGenericParameterType();
    } else if ((parameterType == HttpEntity.class || parameterType == RequestEntity.class)
        && parameter.getGenericParameterType() instanceof ParameterizedType entity) {
      type = entity.getActualTypeArguments()[0];
    } else {
      return null;
    }
    return GenericTypeResolver.resolveType(type, parameter.getContainingClass());
  }

  private static boolean httpEntity(Class<?> type) {
    return HttpEntity.class.isAssignableFrom(type) && !RequestEntity.class.isAssignableFrom(type);
  }

  private static Type declaredResponseBody(HandlerMethod handler) {
    MethodParameter returnType = handler.getReturnType();
    Type declaring = projectType(handler.getBeanType(), returnType.getDeclaringClass());
    Map<TypeVariable<?>, Type> bindings = new HashMap<>();
    collectBindings(declaring, bindings);
    Type declared = substitute(returnType.getGenericParameterType(), bindings);
    // Require a concrete declaration instead of falling back to a type variable's upper bound.
    if (!bound(declared)) {
      throw unsupportedType();
    }
    return httpEntity(ResolvableType.forType(declared).toClass())
        ? genericArgument(declared, HttpEntity.class)
        : declared;
  }

  private static Type resourceType(Type body) {
    Class<?> bodyClass = ResolvableType.forType(body).toClass();
    boolean nullable = bodyClass == JsonApiNullableResponse.class;
    Type value =
        nullable || bodyClass == JsonApiResponse.class ? genericArgument(body, bodyClass) : body;
    if (!nullable && Iterable.class.isAssignableFrom(ResolvableType.forType(value).toClass())) {
      value = genericArgument(value, Iterable.class);
    }
    Class<?> raw = ResolvableType.forType(value).toClass();
    if (raw == Object.class
        || raw == Void.class
        || raw.isArray()
        || raw.isPrimitive()
        || CharSequence.class.isAssignableFrom(raw)
        || Iterable.class.isAssignableFrom(raw)
        || HttpEntity.class.isAssignableFrom(raw)
        || raw == JsonApiResponse.class
        || raw == JsonApiNullableResponse.class
        || isAsyncResponse(raw)
        || !bound(value)) {
      throw unsupportedType();
    }
    return value;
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

  private static boolean bound(Type type) {
    return switch (type) {
      case Class<?> raw ->
          raw.getTypeParameters().length == 0 && boundOwner(raw, raw.getDeclaringClass());
      case ParameterizedType declared when declared.getRawType() instanceof Class<?> raw ->
          boundOwner(raw, declared.getOwnerType())
              && Arrays.stream(declared.getActualTypeArguments())
                  .allMatch(MutationRepresentation::bound);
      default -> false;
    };
  }

  private static boolean boundOwner(Class<?> raw, @Nullable Type owner) {
    return owner == null || Modifier.isStatic(raw.getModifiers()) || bound(owner);
  }

  // Spring's projected ResolvableType can expose a TypeVariable even after it knows the raw class.
  // Substitute each supertype declaration so owners survive wrapper and iterable projection.
  private static Type genericArgument(Type declaration, Class<?> container) {
    if (projectType(declaration, container) instanceof ParameterizedType parameterized) {
      return parameterized.getActualTypeArguments()[0];
    }
    throw unsupportedType();
  }

  private static Type projectType(Type declaration, Class<?> target) {
    ResolvableType view = ResolvableType.forType(declaration);
    if (view.toClass() == target) {
      return declaration;
    }
    ResolvableType parent =
        Stream.concat(Arrays.stream(view.getInterfaces()), Stream.of(view.getSuperType()))
            .filter(candidate -> target.isAssignableFrom(candidate.toClass()))
            .findFirst()
            .orElseThrow(MutationRepresentation::unsupportedType);
    Map<TypeVariable<?>, Type> bindings = new HashMap<>();
    collectBindings(declaration, bindings);
    return projectType(substitute(parent.getType(), bindings), target);
  }

  private static void collectBindings(@Nullable Type type, Map<TypeVariable<?>, Type> bindings) {
    if (type instanceof ParameterizedType parameterized
        && parameterized.getRawType() instanceof Class<?> raw) {
      collectBindings(parameterized.getOwnerType(), bindings);
      TypeVariable<?>[] variables = raw.getTypeParameters();
      Type[] arguments = parameterized.getActualTypeArguments();
      for (int i = 0; i < variables.length; i++) {
        bindings.put(variables[i], arguments[i]);
      }
    }
  }

  private static Type substitute(Type type, Map<?, Type> bindings) {
    return switch (type) {
      case ParameterizedType declaration -> substituteParameterized(declaration, bindings);
      case TypeVariable<?> variable
          when bindings.get(variable) instanceof Type actual && !actual.equals(variable) ->
          substitute(actual, bindings);
      default -> type;
    };
  }

  private static Type substituteParameterized(
      ParameterizedType declaration, Map<?, Type> bindings) {
    Type owner = declaration.getOwnerType();
    Type resolvedOwner = owner == null ? null : substitute(owner, bindings);
    List<Type> arguments = List.of(declaration.getActualTypeArguments());
    List<Type> resolvedArguments =
        arguments.stream().map(type -> substitute(type, bindings)).toList();
    if (Objects.equals(owner, resolvedOwner) && arguments.equals(resolvedArguments)) {
      return declaration;
    }
    return new ResolvedType(declaration.getRawType(), resolvedOwner, resolvedArguments);
  }

  private record ResolvedType(Type raw, @Nullable Type owner, List<Type> arguments)
      implements ParameterizedType {
    @Override
    public Type getRawType() {
      return raw;
    }

    @Override
    public @Nullable Type getOwnerType() {
      return owner;
    }

    @Override
    public Type[] getActualTypeArguments() {
      return arguments.toArray(Type[]::new);
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof ParameterizedType type
          && raw.equals(type.getRawType())
          && Objects.equals(owner, type.getOwnerType())
          && arguments.equals(List.of(type.getActualTypeArguments()));
    }

    @Override
    public int hashCode() {
      return raw.hashCode() ^ Objects.hashCode(owner) ^ arguments.hashCode();
    }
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
