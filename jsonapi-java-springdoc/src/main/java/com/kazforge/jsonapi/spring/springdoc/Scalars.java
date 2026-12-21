package com.kazforge.jsonapi.spring.springdoc;

import static com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.*;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import jakarta.validation.groups.Default;
import jakarta.validation.metadata.*;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.*;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.Nullness;
import org.springframework.validation.annotation.ValidationAnnotationUtils;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.introspect.AnnotatedMember;
import tools.jackson.databind.introspect.BeanPropertyDefinition;

/** Join Core's logical names to Swagger properties and active MVC validation constraints. */
@NullMarked
final class Scalars {
  private final Map<String, BeanPropertyDefinition> properties = new HashMap<>();
  private final BeanDescriptor bean;
  private final Set<String> notes;
  private final Class<?>[] groups;
  private final Schema<?> resolved;

  Scalars(
      Class<?> model,
      @Nullable MethodParameter input,
      Validator validator,
      Components components,
      Set<String> notes) {
    var mapper = Json31.mapper();
    mapper
        ._serializationContext()
        .introspectBeanDescription(mapper.constructType(model))
        .findProperties()
        .forEach(property -> properties.put(property.getInternalName(), property));
    this.notes = notes;
    bean = validator.getConstraintsForClass(model);
    // MVC uses the first validation-triggering annotation on the body parameter.
    var hints =
        input == null
            ? null
            : Arrays.stream(input.getParameterAnnotations())
                .map(ValidationAnnotationUtils::determineValidationHints)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    if (hints == null) {
      groups = new Class<?>[0];
    } else if (hints.length == 0) {
      groups = new Class<?>[] {Default.class};
    } else {
      groups = Arrays.copyOf(hints, hints.length, Class[].class);
    }
    // Resolution in a scratch registry prevents adding or changing application components.
    var local = new Components();
    var ref = SpringDocAnnotationsUtils.extractSchema(local, model, null, null, SpecVersion.V31);
    String key = Objects.requireNonNull(ref.get$ref()).substring("#/components/schemas/".length());
    var shared = components.getSchemas();
    var localSchema = Objects.requireNonNull(local.getSchemas().get(key));
    var sharedSchema = shared == null ? null : shared.get(key);
    resolved =
        sharedSchema != null
                && mapper.valueToTree(sharedSchema).equals(mapper.valueToTree(localSchema))
            ? sharedSchema
            : localSchema;
  }

  static ScalarValue query(
      MethodParameter binding,
      @Nullable PropertyDescriptor property,
      Components components,
      Set<String> notes) {
    var override = binding.getParameterAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
    var schema =
        SpringDocAnnotationsUtils.extractSchema(
            components,
            binding.getGenericParameterType(),
            null,
            override == null ? null : new Annotation[] {override},
            SpecVersion.V31);
    var constraints = active(property, false, Default.class);
    var name = binding.getParameter().getName();
    boolean repeated = binding.getParameterType() == List.class;
    if (!replacesSchema(override)) {
      schema = Json31.mapper().convertValue(schema, Schema.class);
      for (var constraint : constraints) apply(schema, constraint, name, notes);
      if (repeated) {
        for (var constraint : active(property, true, Default.class))
          apply(schema.getItems(), constraint, name, notes);
      }
    }
    // Missing repeated inputs bind to an empty list, never null.
    boolean required =
        repeated ? Objects.requireNonNullElse(schema.getMinItems(), 0) > 0 : isNonNull(constraints);
    return new ScalarValue(schema, required);
  }

  ScalarValue project(Attribute attribute) {
    var property = properties.get(attribute.logicalName());
    var member = property == null ? null : property.getPrimaryMember();
    var descriptor = bean.getConstraintsForProperty(attribute.logicalName());
    boolean tracked = attribute.omission() == Omission.TRACKED;
    var constraints = active(descriptor, tracked, groups);
    boolean nonNull = isNonNull(constraints);
    var override =
        member == null
            ? null
            : member.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
    boolean required = !tracked && required(nonNull, override);
    var source =
        resolved.getProperties().get(property == null ? attribute.name() : property.getName());
    if (source != null && replacesSchema(override)) {
      return new ScalarValue(source, required);
    }
    var scalar =
        resolveScalar(
            attribute,
            member,
            override,
            tracked || inactive(descriptor, constraints) ? null : source);
    // Springdoc also caches unwrapped scalar results across operations.
    scalar = Json31.mapper().convertValue(scalar, Schema.class);
    rejectUnsupported(attribute, scalar);
    if (constraints.stream().anyMatch(Pattern.class::isInstance)) scalar.setPattern(null);
    for (var constraint : constraints) apply(scalar, constraint, attribute.name(), notes);
    boolean nullable = !nonNull && acceptsNull(attribute, member);
    return new ScalarValue(applyNullability(attribute, scalar, nullable), required);
  }

  private Schema<?> resolveScalar(
      Attribute attribute,
      @Nullable AnnotatedMember member,
      io.swagger.v3.oas.annotations.media.@Nullable Schema override,
      @Nullable Schema<?> source) {
    if (member != null && hasCodecOrFormat(member)) {
      notes.add(attribute.name() + ": property codec or format requires an application schema");
      var scalar = new Schema<>();
      if (override != null) scalar.setDescription(override.description());
      return scalar;
    }
    if (source != null) return source;
    return SpringDocAnnotationsUtils.extractSchema(
        new Components(),
        attribute.javaHint(),
        null,
        override == null ? null : new Annotation[] {override},
        SpecVersion.V31);
  }

  private static boolean replacesSchema(
      io.swagger.v3.oas.annotations.media.@Nullable Schema override) {
    return override != null
        && (!override.type().isBlank()
            || override.types().length > 0
            || !override.ref().isBlank()
            || override.implementation() != Void.class
            || override.oneOf().length > 0);
  }

  private static boolean acceptsNull(Attribute attribute, @Nullable AnnotatedMember member) {
    if (attribute.explicitNull() != ExplicitNull.UNKNOWN)
      return attribute.explicitNull() == ExplicitNull.ACCEPTED;
    if (member == null) return false;
    return switch (member.getMember()) {
      case Method method -> Nullness.forMethodReturnType(method) == Nullness.NULLABLE;
      case Field field -> Nullness.forField(field) == Nullness.NULLABLE;
      default -> false;
    };
  }

  private static boolean isNonNull(List<Annotation> constraints) {
    return constraints.stream()
        .anyMatch(constraint ->
            constraint instanceof NotBlank
                || constraint instanceof NotNull
                || constraint instanceof NotEmpty);
  }

  @SuppressWarnings("deprecation")
  private static boolean required(
      boolean nonNull, io.swagger.v3.oas.annotations.media.@Nullable Schema override) {
    if (override == null) return nonNull;
    return switch (override.requiredMode()) {
      case REQUIRED -> true;
      case NOT_REQUIRED -> false;
      case AUTO -> override.required() || nonNull;
    };
  }

  private static boolean hasCodecOrFormat(AnnotatedMember member) {
    return member.hasAnnotation(JsonFormat.class)
        || member.hasAnnotation(JsonSerialize.class)
        || member.hasAnnotation(JsonDeserialize.class);
  }

  private static void rejectUnsupported(Attribute attribute, Schema<?> scalar) {
    if (scalar.get$ref() != null
        || scalar.getItems() != null
        || scalar.getProperties() != null
        || scalar.getOneOf() != null)
      throw new UnsupportedOperationException("Unsupported attribute " + attribute.name());
  }

  // Swagger applies validation without MVC's group selection. If that would leak an
  // inactive constraint, start from the scalar type and reapply only active metadata.
  private static boolean inactive(
      @Nullable PropertyDescriptor property, List<Annotation> constraints) {
    return property != null
        && property.getConstraintDescriptors().stream()
            .anyMatch(constraint -> !constraints.contains(constraint.getAnnotation()));
  }

  private static Schema<?> applyNullability(
      Attribute attribute, Schema<?> scalar, boolean nullable) {
    if (nullable && scalar.getTypes() != null) {
      if (scalar.getEnum() != null) {
        var union = new Schema<>();
        union.addAnyOfItem(scalar);
        union.addAnyOfItem(WireSchemas.typedSchema("null"));
        scalar = union;
      } else {
        var types = new LinkedHashSet<>(scalar.getTypes());
        types.add("null");
        scalar.setTypes(types);
      }
    }
    if (attribute.explicitNull() == ExplicitNull.REJECTED && scalar.getTypes() == null)
      scalar.setNot(WireSchemas.typedSchema("null"));
    return scalar;
  }

  private static List<Annotation> active(
      @Nullable PropertyDescriptor property, boolean tracked, Class<?>... groups) {
    if (property == null || groups.length == 0) return List.of();
    var descriptors = new ArrayList<ElementDescriptor>();
    if (tracked) descriptors.addAll(property.getConstrainedContainerElementTypes());
    else descriptors.add(property);
    return descriptors.stream()
        .flatMap(descriptor ->
            descriptor
                .findConstraints()
                .unorderedAndMatchingGroups(groups)
                .getConstraintDescriptors()
                .stream())
        .map(ConstraintDescriptor::getAnnotation)
        .map(Annotation.class::cast)
        .sorted(Comparator.comparing(Annotation::toString))
        .toList();
  }

  private static void apply(
      Schema<?> schema, Annotation constraint, String name, Set<String> notes) {
    switch (constraint) {
      case NotNull ignored -> {
        // Non-nullness is reflected through the required flag.
      }
      case NotBlank ignored -> {
        schema.setMinLength(Math.max(1, Objects.requireNonNullElse(schema.getMinLength(), 0)));
        pattern(schema, "\\S");
      }
      case NotEmpty ignored when schema.getItems() != null ->
          schema.setMinItems(Math.max(1, Objects.requireNonNullElse(schema.getMinItems(), 0)));
      case NotEmpty ignored ->
          schema.setMinLength(Math.max(1, Objects.requireNonNullElse(schema.getMinLength(), 0)));
      case Size size when schema.getItems() != null -> {
        if (size.min() > 0)
          schema.setMinItems(
              Math.max(size.min(), Objects.requireNonNullElse(schema.getMinItems(), 0)));
        if (size.max() < Integer.MAX_VALUE)
          schema.setMaxItems(
              Math.min(
                  size.max(), Objects.requireNonNullElse(schema.getMaxItems(), Integer.MAX_VALUE)));
      }
      case Size size -> {
        if (size.min() > 0)
          schema.setMinLength(
              Math.max(size.min(), Objects.requireNonNullElse(schema.getMinLength(), 0)));
        if (size.max() < Integer.MAX_VALUE)
          schema.setMaxLength(
              Math.min(
                  size.max(),
                  Objects.requireNonNullElse(schema.getMaxLength(), Integer.MAX_VALUE)));
      }
      case Min min -> {
        var bound = BigDecimal.valueOf(min.value());
        schema.setMinimum(bound.max(Objects.requireNonNullElse(schema.getMinimum(), bound)));
      }
      case Max max -> {
        var bound = BigDecimal.valueOf(max.value());
        schema.setMaximum(bound.min(Objects.requireNonNullElse(schema.getMaximum(), bound)));
      }
      case Pattern pattern -> {
        if (pattern.flags().length > 0
            || pattern.regexp().contains("(?")
            || pattern.regexp().contains("{java")) {
          notes.add(name + ": Java-specific pattern requires application validation");
          schema.setPattern(null);
        } else pattern(schema, "^(?:" + pattern.regexp() + ")$");
      }
      default ->
          notes.add(
              name
                  + ": verify "
                  + constraint.annotationType().getSimpleName()
                  + " in the application");
    }
  }

  private static void pattern(Schema<?> schema, String regex) {
    schema.addAllOfItem(new Schema<>().pattern(regex));
  }
}

@NullMarked
record ScalarValue(Schema<?> schema, boolean required) {}
