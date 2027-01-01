package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.core.model.DocumentData;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import com.kazforge.jsonapi.diagnostic.MappingLocation;
import java.io.Serial;
import java.util.Map;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageNotReadableException;

/** A rejected typed PATCH member with a document-relative error pointer. */
public final class RejectedPatchMemberException extends HttpMessageNotReadableException {
  @Serial private static final long serialVersionUID = 1L;
  private static final String ATTRIBUTES = "/attributes/";
  private final MappingDiagnostic diagnostic;
  private final String pointer;

  private RejectedPatchMemberException(
      JsonApiMappingException failure, HttpInputMessage input, MappingLocation location) {
    super("Invalid JSON:API resource document", failure, input);
    diagnostic = failure.diagnostic();
    pointer = MappingLocation.of("data").append(location).pointer();
  }

  public MappingDiagnostic diagnostic() {
    return diagnostic;
  }

  public String pointer() {
    return pointer;
  }

  /** Leave declaration and conversion failures to the usual mapping error handling. */
  public static RuntimeException translate(
      JsonApiMappingException failure, JsonApiDocument document, HttpInputMessage input) {
    var location = failure.location();
    if (location == null) {
      return failure;
    }
    boolean rejected =
        switch (failure.diagnostic()) {
          case NON_DESERIALIZABLE_PROPERTY -> true;
          // This diagnostic also covers conversion failures unrelated to explicit null.
          case UNSUPPORTED_ATTRIBUTE_VALUE ->
              failure.getCause() == null && isNullAttribute(document, location.pointer());
          default -> false;
        };
    return rejected ? new RejectedPatchMemberException(failure, input, location) : failure;
  }

  private static boolean isNullAttribute(JsonApiDocument document, String pointer) {
    if (!pointer.startsWith(ATTRIBUTES)
        || !(document.data() instanceof DocumentData.SingleResource(var resource))
        || resource.attributes() == null) {
      return false;
    }
    String[] segments = pointer.substring(ATTRIBUTES.length()).split("/");
    Map<?, ?> members = resource.attributes().attributes();
    for (int index = 0; index < segments.length - 1; index++) {
      if (!(members.get(unescape(segments[index])) instanceof Map<?, ?> nested)) {
        return false;
      }
      members = nested;
    }
    String name = unescape(segments[segments.length - 1]);
    return members.containsKey(name) && members.get(name) == null;
  }

  private static String unescape(String segment) {
    return segment.replace("~1", "/").replace("~0", "~");
  }
}
