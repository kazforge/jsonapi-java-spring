package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.core.model.ErrorObject;
import com.kazforge.jsonapi.core.model.ErrorSource;
import com.kazforge.jsonapi.core.validation.ValidationRuleCode;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import com.kazforge.jsonapi.query.QueryDiagnostic;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** Protocol errors shared by MVC and Springdoc. Core diagnostics retain their own codes. */
public enum ProtocolError {
  INVALID_REQUEST_DOCUMENT(
      HttpStatus.BAD_REQUEST, "INVALID_REQUEST_DOCUMENT", "Invalid JSON:API resource document"),
  INVALID_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Invalid request"),
  INVALID_ARGUMENT(HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", "Invalid request argument"),
  INVALID_QUERY_PARAMETER(
      HttpStatus.BAD_REQUEST, "INVALID_QUERY_PARAMETER", "Invalid query parameter"),
  UNSUPPORTED_QUERY_PARAMETER(
      HttpStatus.BAD_REQUEST, "UNSUPPORTED_QUERY_PARAMETER", "Unsupported query parameter"),
  RESPONSE_SERIALIZATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "RESPONSE_SERIALIZATION_FAILED",
      HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase()),
  RESOURCE_BINDING_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "RESOURCE_BINDING_FAILED",
      HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase()),
  CLIENT_GENERATED_ID_NOT_ALLOWED(
      HttpStatus.FORBIDDEN,
      MappingDiagnostic.CLIENT_GENERATED_ID_NOT_ALLOWED.name(),
      "Client-generated IDs are not allowed",
      ErrorSource.builder().pointer("/data/id").build()),
  ENDPOINT_IDENTITY_MISMATCH(
      HttpStatus.CONFLICT,
      ValidationRuleCode.ENDPOINT_IDENTITY_MISMATCH.name(),
      "Resource identity conflicts with endpoint"),
  NOT_ACCEPTABLE(
      HttpStatus.NOT_ACCEPTABLE,
      "NOT_ACCEPTABLE",
      HttpStatus.NOT_ACCEPTABLE.getReasonPhrase(),
      ErrorSource.builder().header(HttpHeaders.ACCEPT).build()),
  UNSUPPORTED_MEDIA_TYPE(
      HttpStatus.UNSUPPORTED_MEDIA_TYPE,
      "UNSUPPORTED_MEDIA_TYPE",
      HttpStatus.UNSUPPORTED_MEDIA_TYPE.getReasonPhrase(),
      ErrorSource.builder().header(HttpHeaders.CONTENT_TYPE).build());

  private final HttpStatus status;
  private final String code;
  private final String title;
  private final @Nullable ErrorSource defaultSource;

  ProtocolError(HttpStatus status, String code, String title) {
    this(status, code, title, null);
  }

  ProtocolError(HttpStatus status, String code, String title, @Nullable ErrorSource source) {
    this.defaultSource = source;
    this.status = status;
    this.code = code;
    this.title = title;
  }

  public HttpStatus status() {
    return status;
  }

  public ErrorObject error() {
    return error(defaultSource);
  }

  public static ErrorObject invalidQuery(QueryDiagnostic diagnostic, @Nullable String parameter) {
    return INVALID_QUERY_PARAMETER.error(
        parameter == null ? null : ErrorSource.ofParameter(parameter), diagnostic.name());
  }

  public String title() {
    return title;
  }

  public ErrorObject error(@Nullable ErrorSource source) {
    return error(source, code);
  }

  ErrorObject error(@Nullable ErrorSource source, String errorCode) {
    return ErrorObject.builder()
        .status(Integer.toString(status.value()))
        .code(errorCode)
        .title(title)
        .source(source)
        .build();
  }
}
