package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.aggregate.ValidationContext;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;

/** Internal buffered response writing for converters and explicit documents. */
public final class JsonApiBodyWriter {
  private static final System.Logger LOGGER = System.getLogger(JsonApiBodyWriter.class.getName());
  private static final MediaType JSON_API = MediaType.parseMediaType("application/vnd.api+json");

  private JsonApiBodyWriter() {}

  public static void write(
      ByteArrayOutputStream body, HttpOutputMessage output, @Nullable HttpServletResponse response)
      throws IOException {
    if (response != null) {
      if (response.isCommitted()) {
        return;
      }
      resetOutput(response, response.getStatus());
    }
    output.getHeaders().setContentType(JSON_API);
    output.getHeaders().setContentLength(body.size());
    output.getBody().write(body.toByteArray());
  }

  public static void writeDocument(
      JsonApi runtime,
      JsonApiDocument document,
      int status,
      HttpHeaders statusHeaders,
      HttpServletResponse response)
      throws IOException {
    writeDocument(runtime, document, null, status, statusHeaders, response);
  }

  public static void writeDocument(
      JsonApi runtime,
      JsonApiDocument document,
      @Nullable ValidationContext context,
      int status,
      HttpHeaders statusHeaders,
      HttpServletResponse response)
      throws IOException {
    Objects.requireNonNull(document, "document");
    if (status < 100 || status > 599) {
      throw new IllegalArgumentException("HTTP status must be between 100 and 599");
    }
    if (response.isCommitted()) {
      return;
    }

    byte[] body;
    try {
      body = serialize(runtime, document, context);
    } catch (RuntimeException failure) {
      LOGGER.log(System.Logger.Level.WARNING, "JSON:API response serialization failed", failure);
      status = ProtocolError.RESPONSE_SERIALIZATION_FAILED.status().value();
      statusHeaders = HttpHeaders.EMPTY;
      try {
        body =
            serialize(
                runtime,
                JsonApiDocument.withError(ProtocolError.RESPONSE_SERIALIZATION_FAILED.error()),
                null);
      } catch (RuntimeException errorFailure) {
        LOGGER.log(
            System.Logger.Level.WARNING, "JSON:API error serialization failed", errorFailure);
        body = new byte[0];
      }
    }

    HttpHeaders originalHeaders = resetOutput(response, status);
    addHeaders(response, statusHeaders);
    mergeVary(response);
    response.setContentLength(body.length);
    try {
      response.getOutputStream().write(body);
    } catch (IOException failure) {
      if (!statusHeaders.isEmpty() && !response.isCommitted()) {
        for (String name : statusHeaders.headerNames()) {
          response.setHeader(name, null);
          originalHeaders.getOrEmpty(name).forEach(value -> response.addHeader(name, value));
        }
        mergeVary(response);
      }
      throw failure;
    }
  }

  private static byte[] serialize(
      JsonApi runtime, JsonApiDocument document, @Nullable ValidationContext context) {
    String json =
        context == null
            ? runtime.documents().write(document)
            : runtime.documents().write(document, context);
    return json.getBytes(StandardCharsets.UTF_8);
  }

  private static HttpHeaders resetOutput(HttpServletResponse response, int status) {
    HttpHeaders headers = new HttpHeaders();
    for (String name : response.getHeaderNames()) {
      headers.addAll(name, List.copyOf(response.getHeaders(name)));
    }
    // A full reset also clears a previously selected writer; resetBuffer does not.
    response.reset();
    response.setStatus(status);
    addHeaders(response, headers);
    response.setCharacterEncoding((String) null);
    response.setHeader(HttpHeaders.CONTENT_TYPE, JSON_API.toString());
    return headers;
  }

  private static void addHeaders(HttpServletResponse response, HttpHeaders headers) {
    headers.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
  }

  private static void mergeVary(HttpServletResponse response) {
    for (String value : response.getHeaders(HttpHeaders.VARY)) {
      for (String token : value.split(",")) {
        if ("*".equals(token.trim()) || HttpHeaders.ACCEPT.equalsIgnoreCase(token.trim())) {
          return;
        }
      }
    }
    response.addHeader(HttpHeaders.VARY, HttpHeaders.ACCEPT);
  }
}
