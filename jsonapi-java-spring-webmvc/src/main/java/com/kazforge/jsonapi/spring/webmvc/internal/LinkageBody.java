package com.kazforge.jsonapi.spring.webmvc.internal;

import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiToOneRelationship;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;

/** The declared body types accepted by conventional linkage binding. */
public final class LinkageBody {
  private LinkageBody() {}

  public static boolean supports(HttpMethod method, @Nullable Type type) {
    if (HttpMethod.PATCH.equals(method)) {
      return type == JsonApiToOneRelationship.class || isIdentifierList(type);
    }
    return (HttpMethod.POST.equals(method) || HttpMethod.DELETE.equals(method))
        && isIdentifierList(type);
  }

  public static boolean isIdentifierList(@Nullable Type type) {
    return type instanceof ParameterizedType list
        && list.getRawType() == List.class
        && list.getActualTypeArguments()[0] == ResourceIdentifier.class;
  }
}
