package com.kazforge.jsonapi.spring.webmvc.request;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.query.JsonApiQuery;
import com.kazforge.jsonapi.query.JsonApiQueryParser;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiBodyBinding;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import com.kazforge.jsonapi.spring.webmvc.internal.MutationRepresentation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

/**
 * Prepares query-only request state for opted-in handlers, without reading the request body.
 *
 * <p>Register after the media negotiation interceptor in {@code WebMvcConfigurer#addInterceptors}.
 * Register {@link JsonApiRequestContextArgumentResolver} in {@code addArgumentResolvers} to inject
 * the context into controllers. Use the same runtime as the resource converter to validate
 * representation selection before a conventional mutation.
 */
public class JsonApiRequestContextInterceptor implements AsyncHandlerInterceptor {
  private static final String QUERY_ATTRIBUTE = JsonApiQuery.class.getName() + ".webmvc";
  private final JsonApiQueryParser parser = new JsonApiQueryParser();
  private final @Nullable JsonApi runtime;

  /** Retained for existing registrations. Selected typed mutations require a runtime. */
  public JsonApiRequestContextInterceptor() {
    this.runtime = null;
  }

  /** Creates an interceptor backed by the application's configured JSON:API runtime. */
  public JsonApiRequestContextInterceptor(JsonApi runtime) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    JsonApiBodyBinding.clear(request);
    prepareContext(request, handler);
    return true;
  }

  @Override
  public void afterCompletion(
      HttpServletRequest request,
      HttpServletResponse response,
      Object handler,
      @Nullable Exception ex) {
    JsonApiBodyBinding.clear(request);
  }

  @Override
  public void afterConcurrentHandlingStarted(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    JsonApiBodyBinding.clear(request);
  }

  private void prepareContext(HttpServletRequest request, Object handler) {
    request.removeAttribute(JsonApiRequestContext.ATTRIBUTE);
    if (!(handler instanceof HandlerMethod method)) {
      return;
    }
    JsonApiEndpoint endpoint = JsonApiHandlers.findEndpoint(method);
    if (endpoint == null) {
      return;
    }
    String rawQuery = request.getQueryString();
    String input = rawQuery == null ? "" : rawQuery;
    Object cached = request.getAttribute(QUERY_ATTRIBUTE);
    JsonApiQuery query;
    if (cached instanceof CachedQuery(var cachedInput, var cachedQuery)
        && cachedInput.equals(input)) {
      query = cachedQuery;
    } else {
      query = parser.parseRaw(input);
      request.setAttribute(QUERY_ATTRIBUTE, new CachedQuery(input, query));
    }
    var context =
        new JsonApiRequestContext(
            HttpMethod.valueOf(request.getMethod()), endpoint.primaryDataContext(), query);
    request.setAttribute(JsonApiRequestContext.ATTRIBUTE, context);
    MutationRepresentation.validate(context, method, runtime);
  }

  private record CachedQuery(String input, JsonApiQuery query) {}
}
