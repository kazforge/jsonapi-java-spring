package com.kazforge.jsonapi.spring.springdoc;

import static com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.*;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.kazforge.jsonapi.patch.PatchPresence;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.ModelCopy;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import jakarta.validation.groups.Default;
import jakarta.validation.metadata.*;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.Nullness;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.validation.annotation.ValidationAnnotationUtils;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.introspect.AnnotatedMember;
import tools.jackson.databind.introspect.BeanPropertyDefinition;

/** Join Core's logical names to Swagger properties and active MVC validation constraints. */
final class Scalars {
  // Infer only simple ASCII literals or a single character class with an optional quantifier.
  private static final java.util.regex.Pattern PORTABLE_PATTERN =
      java.util.regex.Pattern.compile("[A-Za-z0-9 _-]+|\\[[A-Za-z0-9 _-]+\\][+*?]?");

  private final Map<String, BeanPropertyDefinition> properties = new HashMap<>();
  private final Map<String, io.swagger.v3.oas.annotations.media.Schema> overrides = new HashMap<>();
  private final BeanDescriptor bean;
  private final Set<String> notes;
  private final Class<?>[] groups;
  private final Components local = new Components();
  private final @Nullable Validated validated;
  private final Schema<?> resolved;

  Scalars(Class<?> model, @Nullable MethodParameter input, Validator validator, Set<String> notes) {
    var mapper = Json31.mapper();
    mapper
        ._serializationContext()
        .introspectBeanDescription(mapper.constructType(model))
        .findProperties()
        .forEach(property -> {
          properties.put(property.getInternalName(), property);
          var override = schema(property.getPrimaryMember());
          if (override != null) {
            overrides.put(property.getName(), override);
          }
        });
    this.notes = notes;
    bean = validator.getConstraintsForClass(model);
    groups = validationGroups(input);
    validated =
        groups.length == 0
            ? null
            : AnnotationUtils.synthesizeAnnotation(Map.of("value", groups), Validated.class, null);
    // Resolution in a scratch registry prevents adding or changing application components.
    var ref = SpringDocAnnotationsUtils.extractSchema(local, model, null, null, SpecVersion.V31);
    String key = Objects.requireNonNull(ref.get$ref()).substring("#/components/schemas/".length());
    resolved = Objects.requireNonNull(local.getSchemas().get(key));
  }

  static Class<?>[] validationGroups(@Nullable MethodParameter input) {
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
      return new Class<?>[0];
    }
    if (hints.length == 0) {
      return new Class<?>[] {Default.class};
    }
    return Arrays.copyOf(hints, hints.length, Class[].class);
  }

  private static io.swagger.v3.oas.annotations.media.@Nullable Schema schema(
      @Nullable AnnotatedMember member) {
    return member == null
        ? null
        : member.getAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
  }

  boolean visible(String name) {
    var override = overrides.get(name);
    return override == null || !override.hidden();
  }

  List<Annotation> linkageConstraints(Linkage link, boolean patch) {
    // Core supplies the Jackson wire name for bare references, not a Java property name.
    for (var property : properties.values()) {
      if (link.name().equals(property.getName())) {
        return active(bean.getConstraintsForProperty(property.getInternalName()), patch, groups);
      }
    }
    return List.of();
  }

  void applyLinkageBounds(Schema<?> array, List<Annotation> constraints, String name) {
    for (var constraint : constraints) {
      if (constraint instanceof Size || constraint instanceof NotEmpty) {
        apply(array, constraint, name, notes);
      }
    }
  }

  static void query(
      Parameter parameter,
      MethodParameter binding,
      @Nullable PropertyDescriptor property,
      Components components,
      Set<String> notes) {
    var constraints = active(property, false, Default.class);
    boolean repeated = binding.getParameterType() == List.class;
    // Missing repeated inputs bind to an empty list, never null.
    if (parameter.getRequired() == null && queryRequired(constraints, repeated)) {
      parameter.setRequired(true);
    }
    if (parameter.getSchema() != null || parameter.getContent() != null) {
      return;
    }
    var override = binding.getParameterAnnotation(io.swagger.v3.oas.annotations.media.Schema.class);
    var schema =
        SpringDocAnnotationsUtils.extractSchema(
            components,
            binding.getGenericParameterType(),
            null,
            override == null ? null : new Annotation[] {override},
            SpecVersion.V31);
    var name = binding.getParameter().getName();
    if (!replacesSchema(override)) {
      schema = ModelCopy.deepCopy(schema);
      applyConstraints(schema, constraints, name, notes);
      if (repeated) {
        applyConstraints(schema.getItems(), active(property, true, Default.class), name, notes);
      }
    }
    parameter.setSchema(schema);
    if (repeated && parameter.getStyle() == null) {
      parameter.style(Parameter.StyleEnum.FORM).explode(true);
    }
  }

  private static boolean queryRequired(List<Annotation> constraints, boolean repeated) {
    if (!repeated) {
      return isNonNull(constraints);
    }
    return constraints.stream()
        .anyMatch(c -> c instanceof NotEmpty || c instanceof Size size && size.min() > 0);
  }

  void addAttribute(
      Schema<?> attributes,
      Attribute attribute,
      BiFunction<Schema<?>, Components, Schema<?>> stage) {
    var property = properties.get(attribute.logicalName());
    var name = property == null ? attribute.name() : property.getName();
    if (!visible(name)) {
      return;
    }
    var member = property == null ? null : property.getPrimaryMember();
    var descriptor = bean.getConstraintsForProperty(attribute.logicalName());
    boolean tracked = attribute.omission() == Omission.TRACKED;
    var constraints = active(descriptor, tracked, groups);
    boolean nonNull = isNonNull(constraints);
    var override = overrides.get(name);
    if (!tracked && required(name, nonNull)) {
      attributes.addRequiredItem(attribute.name());
    }
    var source = resolved.getProperties().get(name);
    if (tracked || needsProjection(descriptor, constraints)) {
      source = null;
    }
    var cascade = descriptor != null && descriptor.isCascaded() ? validated : null;
    var scalar = resolveScalar(attribute, member, override, source, cascade, stage);
    if (replacesSchema(override)) {
      attributes.addProperty(attribute.name(), scalar);
      return;
    }
    // Springdoc also caches unwrapped scalar results across operations.
    scalar = ModelCopy.deepCopy(scalar);
    applyConstraints(scalar, constraints, attribute.name(), notes);
    boolean nullable = !nonNull && acceptsNull(attribute, member);
    attributes.addProperty(attribute.name(), applyNullability(attribute, scalar, nullable));
  }

  private Schema<?> resolveScalar(
      Attribute attribute,
      @Nullable AnnotatedMember member,
      io.swagger.v3.oas.annotations.media.@Nullable Schema override,
      @Nullable Schema<?> source,
      @Nullable Validated cascade,
      BiFunction<Schema<?>, Components, Schema<?>> stage) {
    if (member != null && hasCodecOrFormat(member) && !replacesSchema(override)) {
      notes.add(attribute.name() + ": property codec or format requires an application schema");
      if (override == null) {
        return new Schema<>();
      }
      var scalar =
          AnnotationsUtils.getSchemaFromAnnotation(override, null, true).orElseGet(Schema::new);
      var format = member.getAnnotation(JsonFormat.class);
      if (format != null
          && format.shape() == JsonFormat.Shape.STRING
          && !override.example().isBlank()) {
        scalar.setExample(override.example());
      }
      return scalar;
    }
    if (!replacesSchema(override)
        && attribute.omission() != Omission.UNSPECIFIED
        && !BeanUtils.isSimpleValueType(attribute.javaHint())
        && hasPresenceMembers(attribute.javaHint())) {
      notes.add(attribute.name() + ": nested PATCH presence members require an application schema");
      return WireSchemas.typedSchema("object");
    }
    if (source != null && cascade == null) {
      return stage.apply(source, local);
    }
    var nested = new Components();
    var value =
        SpringDocAnnotationsUtils.extractSchema(
            nested,
            valueType(attribute),
            null,
            Stream.of(override, cascade).filter(Objects::nonNull).toArray(Annotation[]::new),
            SpecVersion.V31);
    return stage.apply(source != null ? source : value, nested);
  }

  private static boolean hasPresenceMembers(Class<?> type) {
    var mapper = Json31.mapper();
    return mapper
        ._serializationContext()
        .introspectBeanDescription(mapper.constructType(type))
        .findProperties()
        .stream()
        .anyMatch(property -> property.getRawPrimaryType() == PatchPresence.class);
  }

  private Type valueType(Attribute attribute) {
    var property = properties.get(attribute.logicalName());
    if (property != null) {
      var declared = property.getPrimaryType();
      var type = attribute.omission() == Omission.TRACKED ? declared.containedType(0) : declared;
      if (type != null && type.hasRawClass(attribute.javaHint())) {
        return type;
      }
    }
    return attribute.javaHint();
  }

  // Swagger infers constraints before MVC selects groups and before we account for
  // differences between Java strings and JSON Schema. Start with the type in those cases.
  private static boolean needsProjection(
      @Nullable PropertyDescriptor property, List<Annotation> constraints) {
    return property != null
        && property.getConstraintDescriptors().stream()
            .map(ConstraintDescriptor::getAnnotation)
            .anyMatch(a -> a instanceof Pattern || a instanceof Size || !constraints.contains(a));
  }

  static boolean replacesSchema(io.swagger.v3.oas.annotations.media.@Nullable Schema override) {
    return override != null
        && (!override.type().isBlank()
            || override.types().length > 0
            || !override.ref().isBlank()
            || override.implementation() != Void.class
            || override.oneOf().length > 0
            || override.anyOf().length > 0
            || override.allOf().length > 0);
  }

  private static boolean acceptsNull(Attribute attribute, @Nullable AnnotatedMember member) {
    if (attribute.explicitNull() != ExplicitNull.UNKNOWN) {
      return attribute.explicitNull() == ExplicitNull.ACCEPTED;
    }
    if (member == null) {
      return false;
    }
    return switch (member.getMember()) {
      case Method method -> Nullness.forMethodReturnType(method) == Nullness.NULLABLE;
      case Field field -> Nullness.forField(field) == Nullness.NULLABLE;
      default -> false;
    };
  }

  static boolean isNonNull(List<Annotation> constraints) {
    return constraints.stream()
        .anyMatch(constraint ->
            constraint instanceof NotBlank
                || constraint instanceof NotNull
                || constraint instanceof NotEmpty);
  }

  @SuppressWarnings("deprecation")
  boolean required(String name, boolean nonNull) {
    var override = overrides.get(name);
    if (override == null) {
      return nonNull;
    }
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

  private static Schema<?> applyNullability(
      Attribute attribute, Schema<?> scalar, boolean nullable) {
    if (nullable
        && (scalar.get$ref() != null
            || scalar.getEnum() != null
            || scalar.getAllOf() != null
            || scalar.getOneOf() != null
            || scalar.getAnyOf() != null)) {
      var union = new Schema<>();
      union.addAnyOfItem(scalar);
      union.addAnyOfItem(WireSchemas.typedSchema("null"));
      return union;
    }
    if (nullable && scalar.getTypes() != null) {
      var types = new LinkedHashSet<>(scalar.getTypes());
      types.add("null");
      scalar.setTypes(types);
    }
    if (attribute.explicitNull() == ExplicitNull.REJECTED && scalar.getTypes() == null) {
      scalar.setNot(WireSchemas.typedSchema("null"));
    }
    return scalar;
  }

  private static List<Annotation> active(
      @Nullable PropertyDescriptor property, boolean tracked, Class<?>... groups) {
    if (property == null || groups.length == 0) {
      return List.of();
    }
    var descriptors = new ArrayList<ElementDescriptor>();
    if (tracked) {
      descriptors.addAll(property.getConstrainedContainerElementTypes());
    } else {
      descriptors.add(property);
    }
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

  private static void applyConstraints(
      Schema<?> schema, List<Annotation> constraints, String name, Set<String> notes) {
    for (var constraint : constraints) {
      apply(schema, constraint, name, notes);
    }
  }

  private static void apply(
      Schema<?> schema, Annotation constraint, String name, Set<String> notes) {
    switch (constraint) {
      case NotNull ignored -> {
        // Non-nullness is reflected through the required flag.
      }
      case NotBlank ignored -> {
        schema.setMinLength(Math.max(1, Objects.requireNonNullElse(schema.getMinLength(), 0)));
        // Reject ASCII blanks without excluding nonbreaking spaces accepted by @NotBlank.
        pattern(schema, "[^\\t-\\r ]");
      }
      case NotEmpty ignored when schema.getItems() != null ->
          schema.setMinItems(Math.max(1, Objects.requireNonNullElse(schema.getMinItems(), 0)));
      case NotEmpty ignored when schema.getAdditionalProperties() != null ->
          schema.setMinProperties(
              Math.max(1, Objects.requireNonNullElse(schema.getMinProperties(), 0)));
      case NotEmpty ignored ->
          schema.setMinLength(Math.max(1, Objects.requireNonNullElse(schema.getMinLength(), 0)));
      case Size size when schema.getItems() != null -> {
        if (size.min() > 0) {
          schema.setMinItems(
              Math.max(size.min(), Objects.requireNonNullElse(schema.getMinItems(), 0)));
        }
        if (size.max() < Integer.MAX_VALUE) {
          schema.setMaxItems(
              Math.min(
                  size.max(), Objects.requireNonNullElse(schema.getMaxItems(), Integer.MAX_VALUE)));
        }
      }
      case Size size when schema.getAdditionalProperties() != null -> applyMapSize(schema, size);
      case Size size -> {
        // Each code point occupies one or two UTF-16 units in a Java String.
        if (size.min() > 0) {
          schema.setMinLength(
              Math.max(
                  Math.ceilDiv(size.min(), 2),
                  Objects.requireNonNullElse(schema.getMinLength(), 0)));
        }
        if (size.max() < Integer.MAX_VALUE) {
          schema.setMaxLength(
              Math.min(
                  size.max(),
                  Objects.requireNonNullElse(schema.getMaxLength(), Integer.MAX_VALUE)));
        }
        notes.add(name + ": string length bounds approximate @Size in UTF-16 units");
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
        if (pattern.flags().length > 0 || !PORTABLE_PATTERN.matcher(pattern.regexp()).matches()) {
          notes.add(name + ": use @Schema to document this Java pattern");
        } else {
          pattern(schema, "^(?:" + pattern.regexp() + ")$");
        }
      }
      default ->
          notes.add(
              name
                  + ": verify "
                  + constraint.annotationType().getSimpleName()
                  + " in the application");
    }
  }

  private static void applyMapSize(Schema<?> schema, Size size) {
    if (size.min() > 0) {
      schema.setMinProperties(
          Math.max(size.min(), Objects.requireNonNullElse(schema.getMinProperties(), 0)));
    }
    if (size.max() < Integer.MAX_VALUE) {
      schema.setMaxProperties(
          Math.min(
              size.max(),
              Objects.requireNonNullElse(schema.getMaxProperties(), Integer.MAX_VALUE)));
    }
  }

  private static void pattern(Schema<?> schema, String regex) {
    schema.addAllOfItem(new Schema<>().pattern(regex));
  }
}
