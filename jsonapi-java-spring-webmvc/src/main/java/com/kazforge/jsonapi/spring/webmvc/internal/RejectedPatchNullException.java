package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.core.model.DocumentData;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import com.kazforge.jsonapi.diagnostic.MappingLocation;
import java.io.Serial;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageNotReadableException;

/** A typed PATCH failure at a proven explicit null in the validated primary resource. */
public final class RejectedPatchNullException extends HttpMessageNotReadableException {
  @Serial private static final long serialVersionUID = 1L;
  private static final String ATTRIBUTES = "/attributes/";
  private final String pointer;

  private RejectedPatchNullException(
      JsonApiMappingException failure, HttpInputMessage input, MappingLocation location) {
    super("Invalid JSON:API resource document", failure, input);
    pointer = MappingLocation.of("data").append(location).pointer();
  }

  public String pointer() {
    return pointer;
  }

  /** Leave conversion failures and unproven locations to the usual mapping error handling. */
  public static RuntimeException translate(
      JsonApiMappingException failure, JsonApiDocument document, HttpInputMessage input) {
    var location = failure.location();
    if (failure.diagnostic() != MappingDiagnostic.UNSUPPORTED_ATTRIBUTE_VALUE
        || failure.getCause() != null
        || location == null) {
      return failure;
    }
    return isExplicitNull(document, location.pointer())
        ? new RejectedPatchNullException(failure, input, location)
        : failure;
  }

  private static boolean isExplicitNull(JsonApiDocument document, String pointer) {
    if (!pointer.startsWith(ATTRIBUTES)
        || !(document.data() instanceof DocumentData.SingleResource(var resource))
        || resource.attributes() == null) {
      return false;
    }
    @Nullable Object value = resource.attributes().attributes();
    for (String segment : pointer.substring(ATTRIBUTES.length()).split("/")) {
      String name = segment.replace("~1", "/").replace("~0", "~");
      if (!(value instanceof Map<?, ?> object) || !object.containsKey(name)) {
        return false;
      }
      value = object.get(name);
    }
    return value == null;
  }
}
