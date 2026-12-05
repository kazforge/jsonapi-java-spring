package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.core.model.ErrorObject;
import com.kazforge.jsonapi.core.model.ErrorSource;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import java.io.Serial;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Safe client-input diagnostics from query binding or representation validation. */
public final class QueryBindingFailure extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private final ProtocolError reason;
  private final @Nullable String[] parameters;
  private final @Nullable MappingDiagnostic diagnostic;

  public QueryBindingFailure(ProtocolError reason, @Nullable String... parameters) {
    this(reason, null, parameters);
  }

  QueryBindingFailure(MappingDiagnostic diagnostic, String parameter) {
    this(ProtocolError.INVALID_QUERY_PARAMETER, diagnostic, parameter);
  }

  private QueryBindingFailure(
      ProtocolError reason,
      @Nullable MappingDiagnostic diagnostic,
      @Nullable String... parameters) {
    super("Invalid query parameters");
    this.reason = reason;
    this.diagnostic = diagnostic;
    this.parameters = parameters.clone();
  }

  public List<ErrorObject> errors() {
    return Arrays.stream(parameters)
        .map(parameter -> {
          var source = parameter == null ? null : ErrorSource.ofParameter(parameter);
          return diagnostic == null
              ? reason.error(source)
              : reason.error(source, diagnostic.name());
        })
        .toList();
  }
}
