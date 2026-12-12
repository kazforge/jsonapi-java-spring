package com.kazforge.jsonapi.spring.webmvc.error;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.ErrorObject;
import com.kazforge.jsonapi.core.model.ErrorSource;
import com.kazforge.jsonapi.core.validation.ValidationRuleCode;
import com.kazforge.jsonapi.diagnostic.JsonApiDocumentReadException;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import com.kazforge.jsonapi.query.JsonApiQueryException;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiBodyWriter;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiHandlers;
import com.kazforge.jsonapi.spring.webmvc.internal.ProtocolError;
import com.kazforge.jsonapi.spring.webmvc.internal.QueryBindingFailure;
import com.kazforge.jsonapi.spring.webmvc.internal.RejectedPatchNullException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentConversionNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Safe error translation for matched JSON:API endpoints, including failures before request context
 * exists. Register after Spring's {@code @ExceptionHandler} resolver and before its remaining
 * default resolvers. Specific protocol and binding diagnostics take precedence, with source
 * pointers for matched create and typed PATCH validation failures where proven. MVC argument
 * conversion failures and exceptions declaring a 4xx or 5xx status through {@link ErrorResponse} or
 * {@link ResponseStatus} also produce safe error documents. Declared error statuses and applicable
 * headers are retained without exposing exception reasons or details. Unrecognized failures and
 * committed output are left untouched.
 */
public final class JsonApiProtocolExceptionResolver implements HandlerExceptionResolver {
  // These headers describe the exception's original body or framing, not the new document.
  private static final Set<String> BODY_HEADERS =
      Set.of(
          "content-type",
          "content-length",
          "content-encoding",
          "content-language",
          "content-location",
          "content-disposition",
          "content-md5",
          "content-digest",
          "repr-digest",
          "digest",
          "etag",
          "last-modified",
          "transfer-encoding",
          "trailer");

  private final JsonApi runtime;

  public JsonApiProtocolExceptionResolver(JsonApi runtime) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
  }

  @Override
  public @Nullable ModelAndView resolveException(
      HttpServletRequest request,
      HttpServletResponse response,
      @Nullable Object handler,
      Exception exception) {
    if (!JsonApiHandlers.isEndpoint(handler)) {
      return null;
    }
    ProtocolFailure error = classify(request, exception);
    if (error == null) {
      return null;
    }
    try {
      JsonApiBodyWriter.writeDocument(
          runtime,
          error.body().toDocument(),
          error.status().value(),
          applicableHeaders(error.headers()),
          response);
    } catch (IOException transportFailure) {
      // Do not retry writes or delegate a partially written response to another renderer.
      if (!response.isCommitted()) {
        response.resetBuffer();
        response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        response.setContentLength(0);
      }
    }
    return new ModelAndView();
  }

  private static @Nullable ProtocolFailure classify(
      HttpServletRequest request, Exception exception) {
    return switch (exception) {
      case JsonApiQueryException query -> queryFailure(query);
      case QueryBindingFailure invalid ->
          new ProtocolFailure(HttpStatus.BAD_REQUEST, JsonApiErrorResponse.of(invalid.errors()));
      case JsonApiDocumentReadException read -> documentFailure(read);
      case RejectedPatchNullException rejected ->
          diagnosticFailure(
              HttpStatus.BAD_REQUEST,
              MappingDiagnostic.UNSUPPORTED_ATTRIBUTE_VALUE,
              ProtocolError.INVALID_REQUEST_DOCUMENT.title(),
              ErrorSource.builder().pointer(rejected.pointer()).build());
      case HttpMessageNotReadableException read -> unreadableFailure(read);
      case MethodArgumentNotValidException invalidBody ->
          JsonApiErrorResponse.fromValidation(request, invalidBody)
              .map(body -> new ProtocolFailure(HttpStatus.BAD_REQUEST, body))
              .orElseGet(() -> failure(ProtocolError.INVALID_REQUEST));
      case HttpMessageNotWritableException ignored ->
          failure(ProtocolError.RESPONSE_SERIALIZATION_FAILED);
      case HttpMessageConversionException ignored -> failure(ProtocolError.RESOURCE_BINDING_FAILED);
      case MethodArgumentConversionNotSupportedException ignored ->
          failure(ProtocolError.RESOURCE_BINDING_FAILED);
      case MethodArgumentTypeMismatchException ignored -> failure(ProtocolError.INVALID_ARGUMENT);
      case HttpMediaTypeNotAcceptableException media ->
          mediaFailure(ProtocolError.NOT_ACCEPTABLE, HttpHeaders.ACCEPT, media.getHeaders());
      case HttpMediaTypeNotSupportedException media ->
          mediaFailure(
              ProtocolError.UNSUPPORTED_MEDIA_TYPE, HttpHeaders.CONTENT_TYPE, media.getHeaders());
      case ResponseStatusException declared
          when HttpStatus.FORBIDDEN.equals(declared.getStatusCode())
              && declared.getCause() instanceof JsonApiMappingException mapping
              && mapping.diagnostic() == MappingDiagnostic.CLIENT_GENERATED_ID_NOT_ALLOWED ->
          diagnosticFailure(
              HttpStatus.FORBIDDEN,
              mapping.diagnostic(),
              "Client-generated IDs are not allowed",
              ErrorSource.builder().pointer("/data/id").build());
      case ErrorResponse declared -> statusFailure(declared.getStatusCode(), declared.getHeaders());
      default -> annotatedFailure(exception);
    };
  }

  private static ProtocolFailure queryFailure(JsonApiQueryException query) {
    String parameter = query.parameterName();
    return diagnosticFailure(
        HttpStatus.BAD_REQUEST,
        query.diagnostic(),
        "Invalid query parameter",
        parameter == null ? null : ErrorSource.ofParameter(parameter));
  }

  private static ProtocolFailure documentFailure(JsonApiDocumentReadException read) {
    if (read.ruleCode() == ValidationRuleCode.ENDPOINT_IDENTITY_MISMATCH) {
      HttpStatus status = HttpStatus.CONFLICT;
      return new ProtocolFailure(
          status,
          ErrorObject.builder()
              .status(Integer.toString(status.value()))
              .code(ValidationRuleCode.ENDPOINT_IDENTITY_MISMATCH.name())
              .title("Resource identity conflicts with endpoint")
              .build());
    }
    return diagnosticFailure(
        HttpStatus.BAD_REQUEST, read.category(), "Invalid JSON:API document", null);
  }

  private static ProtocolFailure unreadableFailure(HttpMessageNotReadableException read) {
    return switch (read.getCause()) {
      case JsonApiDocumentReadException documentRead -> documentFailure(documentRead);
      case JsonApiMappingException mapping ->
          diagnosticFailure(
              HttpStatus.BAD_REQUEST,
              mapping.diagnostic(),
              ProtocolError.INVALID_REQUEST_DOCUMENT.title(),
              null);
      case null, default -> failure(ProtocolError.INVALID_REQUEST_DOCUMENT);
    };
  }

  private static ProtocolFailure diagnosticFailure(
      HttpStatus status, Enum<?> diagnostic, String title, @Nullable ErrorSource source) {
    ErrorObject error =
        ErrorObject.builder()
            .status(Integer.toString(status.value()))
            .code(diagnostic.name())
            .title(title)
            .source(source)
            .build();
    return new ProtocolFailure(status, error);
  }

  private static ProtocolFailure failure(ProtocolError error) {
    return new ProtocolFailure(error.status(), error.error());
  }

  private static ProtocolFailure mediaFailure(
      ProtocolError error, String header, HttpHeaders headers) {
    return new ProtocolFailure(
        error.status(),
        JsonApiErrorResponse.of(error.error(ErrorSource.builder().header(header).build())),
        headers);
  }

  private static @Nullable ProtocolFailure annotatedFailure(Exception exception) {
    ResponseStatus annotation =
        AnnotatedElementUtils.findMergedAnnotation(exception.getClass(), ResponseStatus.class);
    return annotation == null ? null : statusFailure(annotation.code(), HttpHeaders.EMPTY);
  }

  private static @Nullable ProtocolFailure statusFailure(
      HttpStatusCode status, HttpHeaders headers) {
    if (!status.isError()) {
      return null;
    }
    ErrorObject error =
        ErrorObject.builder()
            .status(Integer.toString(status.value()))
            .title(statusTitle(status))
            .build();
    return new ProtocolFailure(status, JsonApiErrorResponse.of(error), headers);
  }

  private static String statusTitle(HttpStatusCode status) {
    if (status instanceof HttpStatus standard) {
      return standard.getReasonPhrase();
    }
    return status.is5xxServerError()
        ? HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase()
        : "Request failed";
  }

  private static HttpHeaders applicableHeaders(HttpHeaders declared) {
    if (declared.isEmpty()) {
      return HttpHeaders.EMPTY;
    }
    HttpHeaders headers = new HttpHeaders();
    declared.forEach((name, values) -> {
      if (!BODY_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
        headers.addAll(name, values);
      }
    });
    return headers;
  }

  private record ProtocolFailure(
      HttpStatusCode status, JsonApiErrorResponse body, HttpHeaders headers) {
    private ProtocolFailure(HttpStatusCode status, JsonApiErrorResponse body) {
      this(status, body, HttpHeaders.EMPTY);
    }

    private ProtocolFailure(HttpStatusCode status, ErrorObject error) {
      this(status, JsonApiErrorResponse.of(error));
    }
  }
}
