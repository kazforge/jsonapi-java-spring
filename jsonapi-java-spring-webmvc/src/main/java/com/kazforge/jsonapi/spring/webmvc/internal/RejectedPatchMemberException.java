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

/**
 * A typed PATCH failure at an attribute the validated primary resource actually supplied.
 *
 * <p>Core reports both a rejected explicit null and a supplied member without an effective
 * deserialization target at the attribute's resource-relative location. Only a member the document
 * supplied is a client error; a declaration failure at the same location stays a server error.
 */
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

  /** Leave conversion failures and unproven locations to the usual mapping error handling. */
  public static RuntimeException translate(
      JsonApiMappingException failure, JsonApiDocument document, HttpInputMessage input) {
    var location = failure.location();
    if (failure.getCause() != null || location == null) {
      return failure;
    }
    var supplied = suppliedAttribute(document, location.pointer());
    boolean proven =
        switch (failure.diagnostic()) {
          case UNSUPPORTED_ATTRIBUTE_VALUE -> supplied != null && supplied.value() == null;
          case NON_DESERIALIZABLE_PROPERTY -> supplied != null;
          default -> false;
        };
    return proven ? new RejectedPatchMemberException(failure, input, location) : failure;
  }

  /** The attribute at a resource-relative pointer, or null when the document omitted it. */
  private static @Nullable Supplied suppliedAttribute(JsonApiDocument document, String pointer) {
    if (!pointer.startsWith(ATTRIBUTES)
        || !(document.data() instanceof DocumentData.SingleResource(var resource))
        || resource.attributes() == null) {
      return null;
    }
    String[] segments = pointer.substring(ATTRIBUTES.length()).split("/");
    Map<?, ?> members = resource.attributes().attributes();
    for (int index = 0; index < segments.length - 1; index++) {
      if (!(members.get(unescape(segments[index])) instanceof Map<?, ?> nested)) {
        return null;
      }
      members = nested;
    }
    String name = unescape(segments[segments.length - 1]);
    return members.containsKey(name) ? new Supplied(members.get(name)) : null;
  }

  private static String unescape(String segment) {
    return segment.replace("~1", "/").replace("~0", "~");
  }

  private record Supplied(@Nullable Object value) {}
}
