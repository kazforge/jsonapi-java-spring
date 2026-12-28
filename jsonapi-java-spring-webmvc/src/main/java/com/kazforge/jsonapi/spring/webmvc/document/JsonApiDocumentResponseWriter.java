package com.kazforge.jsonapi.spring.webmvc.document;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.aggregate.ValidationContext;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiBodyWriter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.http.HttpHeaders;

/**
 * Explicit advanced document response transport through an application-supplied neutral runtime.
 * This is not an ordinary DTO binder. Runtime document defaults are preserved by delegation.
 */
public final class JsonApiDocumentResponseWriter {
  private final JsonApi runtime;

  public JsonApiDocumentResponseWriter(JsonApi runtime) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
  }

  /**
   * Writes a document with an explicit HTTP status. Serialization completes before response
   * mutation. Serialization failures produce a safe 500; a failure writing that error produces a
   * bodyless 500. Uncommitted output mode is reset, preserving headers, so even a previously
   * selected non-UTF-8 servlet writer cannot recode the body. Committed responses are not
   * rewritten, and transport I/O failures propagate.
   */
  public void write(JsonApiDocument document, int status, HttpServletResponse response)
      throws IOException {
    JsonApiBodyWriter.writeDocument(runtime, document, status, HttpHeaders.EMPTY, response);
  }

  /** Use a relationship context for documents with a top-level {@code links.related}. */
  public void write(
      JsonApiDocument document, ValidationContext context, int status, HttpServletResponse response)
      throws IOException {
    Objects.requireNonNull(context, "context");
    JsonApiBodyWriter.writeDocument(
        runtime, document, context, status, HttpHeaders.EMPTY, response);
  }
}
