package com.kazforge.jsonapi.spring.springdoc;

import static com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.*;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription;
import com.kazforge.jsonapi.patch.PatchPresence;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.ModelCopy;
import io.swagger.v3.oas.annotations.media.ArraySchema;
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
import org.jspecify.annotations.Nullable;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.Nullness;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.util.function.SingletonSupplier;
import org.springframework.validation.annotation.ValidationAnnotationUtils;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.introspect.AnnotatedMember;
import tools.jackson.databind.introspect.AnnotatedParameter;
import tools.jackson.databind.introspect.BeanPropertyDefinition;

/** Join Core's logical names to Swagger properties and active MVC validation constraints. */
final class Scalars {
  // Infer only simple ASCII literals or a single character class with an optional quantifier.
  private static final java.util.regex.Pattern PORTABLE_PATTERN =
      java.util.regex.Pattern.compile("[A-Za-z0-9 _-]+|\\[[A-Za-z0-9 _-]+\\][+*?]?");

  private final Map<String, BeanPropertyDefinition> properties = new HashMap<>();
  private final Map<String, io.swagger.v3.oas.annotations.media.Schema> overrides = new HashMap<>();
  private final Validator validator;
  private final BeanDescriptor bean;
  private final Set<String> notes;
  private final Class<?>[] groups;
  private final Use use;
  private final ModelConverterContext nativeModels =
      new ModelConverterContextImpl(ModelConverters.getInstance(true).getConverters());
  private final WireSchemas schemas;
  private final SingletonSupplier<Schema<?>> resolved;

  Scalars(
      Class<?> model,
      Use use,
      @Nullable MethodParameter input,
      Validator validator,
      WireSchemas schemas) {
    // Join against the property model the operation binds or writes with. An input-only member
    // has no serialization-side type or member, so its Swagger metadata would otherwise be lost.
    this.use = use;
    properties(model, use)
        .forEach(property -> {
          properties.put(property.getInternalName(), property);
          var override = schema(property.getPrimaryMember());
          if (override != null) {
            overrides.put(property.getName(), override);
          }
        });
    this.validator = validator;
    this.schemas = schemas;
    this.notes = schemas.notes;
    bean = validator.getConstraintsForClass(model);
    groups = validationGroups(input);
    resolved = SingletonSupplier.of(() -> nativeModels.resolve(new AnnotatedType(model)));
  }

  private static List<BeanPropertyDefinition> properties(Class<?> model, Use use) {
    var mapper = Json31.mapper();
    var context =
        use == Use.RESOURCE_WRITE
            ? mapper._serializationContext()
            : mapper._deserializationContext();
    return context.introspectBeanDescription(mapper.constructType(model)).findProperties();
  }

  static Schema<Object> identifier(Class<?> model, ResourceDescription description) {
    // Apply the declaration to the wire string. The Java type cannot tell us how the ID is encoded.
    var id = WireSchemas.typedSchema("string");
    var identifier = description.identifier();
    if (identifier == null) {
      return id;
    }
    for (var property : properties(model, description.use())) {
      if (identifier.logicalName().equals(property.getInternalName())) {
        var override = schema(property.getPrimaryMember());
        if (override != null && (!override.type().isBlank() || override.types().length > 0)) {
          // Swagger also uses the declared type to parse examples, so remove it before projection.
          var member = MergedAnnotation.from(override);
          var metadata =
              member.filterAttributes(name -> !name.equals("type") && !name.equals("types"));
          override = MergedAnnotation.of(member.getType(), metadata.asMap()).synthesize();
        }
        AnnotationsUtils.getSchemaFromAnnotation(override, null, null, true, id);
        break;
      }
    }
    return id;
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

  void addAttribute(Schema<?> attributes, Attribute attribute) {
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
    Schema<?> source = resolved.obtain().getProperties().get(name);
    if (tracked || needsProjection(descriptor, constraints)) {
      source = null;
    } else if (source != null) {
      source = ModelCopy.deepCopy(source);
    }
    var scalar = resolveScalar(attribute, member, override, source, descriptor);
    if (replacesSchema(override)) {
      attributes.addProperty(attribute.name(), scalar);
      return;
    }
    applyConstraints(scalar, constraints, attribute.name(), notes);
    boolean nullable = !nonNull && acceptsNull(attribute, member);
    attributes.addProperty(attribute.name(), applyNullability(attribute, scalar, nullable));
  }

  private Schema<?> resolveScalar(
      Attribute attribute,
      @Nullable AnnotatedMember member,
      io.swagger.v3.oas.annotations.media.@Nullable Schema override,
      @Nullable Schema<?> source,
      @Nullable PropertyDescriptor descriptor) {
    if (override != null && !override.ref().isBlank()) {
      return source != null ? source : new Schema<>().$ref(override.ref());
    }
    boolean simple = BeanUtils.isSimpleValueType(attribute.javaHint());
    if (!replacesSchema(override)) {
      if (member != null && hasCodecOrFormat(member)) {
        return codecSchema(attribute, member, override);
      }
      if (!simple
          && attribute.omission() != Omission.UNSPECIFIED
          && hasPresenceMembers(attribute.javaHint())) {
        notes.add(
            attribute.name() + ": nested PATCH presence members require an application schema");
        return WireSchemas.typedSchema("object");
      }
    }
    if (source != null && simple && source.get$ref() == null) {
      return source;
    }
    var array = member == null ? null : member.getAnnotation(ArraySchema.class);
    var items = itemDescriptors(attribute, descriptor, override, array);
    return resolveValue(attribute, array == null ? override : array, source, descriptor, items);
  }

  private Schema<?> resolveValue(
      Attribute attribute,
      @Nullable Annotation override,
      @Nullable Schema<?> source,
      @Nullable PropertyDescriptor descriptor,
      Set<ContainerElementTypeDescriptor> items) {
    var type = new AnnotatedType(valueType(attribute)).resolveAsRef(true);
    if (override != null) {
      type.ctxAnnotations(new Annotation[] {override});
    }
    boolean projectItems = items.stream().anyMatch(ElementDescriptor::hasConstraints);
    var variants = new HashSet<String>();
    // A changed child reference can also change its parent. Let Swagger rebuild references,
    // including cycles, only while another model needs a distinct name.
    Set<String> conflicts;
    do {
      var resolver = new AttributeResolver(validator, schemas, variants, descriptor, groups, use);
      var context = resolver.context();
      Schema<?> value = context.resolve(type);
      conflicts = schemas.stageAttribute(context, nativeModels);
      if (conflicts.isEmpty()) {
        if (projectItems && value.getItems() != null) {
          resolver.applyItemConstraints(value.getItems(), active(items, groups), attribute.name());
          // Keep the native array's access markers and other property annotations.
          return Objects.requireNonNullElse(source, value).items(value.getItems());
        }
        return variants.isEmpty() && source != null ? source : value;
      }
    } while (variants.addAll(conflicts));
    notes.add(attribute.name() + ": conflicting component requires an application schema");
    return new Schema<>();
  }

  static boolean replacesItems(@Nullable ArraySchema array) {
    return array != null && replacesSchema(array.schema());
  }

  private static Set<ContainerElementTypeDescriptor> itemDescriptors(
      Attribute attribute,
      @Nullable PropertyDescriptor property,
      io.swagger.v3.oas.annotations.media.@Nullable Schema override,
      @Nullable ArraySchema array) {
    if (property == null
        || !Collection.class.isAssignableFrom(attribute.javaHint())
        || replacesSchema(override)
        || replacesItems(array)) {
      return Set.of();
    }
    var elements = property.getConstrainedContainerElementTypes();
    if (attribute.omission() == Omission.TRACKED) {
      // PatchPresence has one type argument, the supplied collection.
      return elements.stream()
          .findFirst()
          .map(ContainerDescriptor::getConstrainedContainerElementTypes)
          .orElse(Set.of());
    }
    return elements;
  }

  private Schema<?> codecSchema(
      Attribute attribute,
      AnnotatedMember member,
      io.swagger.v3.oas.annotations.media.@Nullable Schema override) {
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

  private boolean hasPresenceMembers(Class<?> type) {
    return properties(type, use).stream()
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
    if (member instanceof AnnotatedParameter parameter) {
      var parameters = parameter.getOwner().getNativeParameters();
      return parameters.length > parameter.getIndex()
          && Nullness.forParameter(parameters[parameter.getIndex()]) == Nullness.NULLABLE;
    }
    return switch (member.getMember()) {
      // A mutator declares nullness on its value parameter; an accessor on its return type.
      case Method method ->
          method.getParameterCount() == 1
              ? Nullness.forParameter(method.getParameters()[0]) == Nullness.NULLABLE
              : Nullness.forMethodReturnType(method) == Nullness.NULLABLE;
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

  static List<Annotation> active(
      @Nullable PropertyDescriptor property, boolean tracked, Class<?>... groups) {
    if (property == null) {
      return List.of();
    }
    return active(
        tracked ? property.getConstrainedContainerElementTypes() : List.of(property), groups);
  }

  private static List<Annotation> active(
      Collection<? extends ElementDescriptor> descriptors, Class<?>... groups) {
    if (groups.length == 0) {
      return List.of();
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

  static void apply(Schema<?> schema, Annotation constraint, String name, Set<String> notes) {
    switch (constraint) {
      case NotNull ignored -> {
        // Non-nullness is reflected through the required flag.
      }
      case NotBlank ignored -> {
        schema.setMinLength(Math.max(1, Objects.requireNonNullElse(schema.getMinLength(), 0)));
        // Reject ASCII blanks without excluding nonbreaking spaces accepted by @NotBlank.
        pattern(schema, "[^\\t-\\r ]");
      }
      case NotEmpty ignored -> applySize(schema, 1, Integer.MAX_VALUE);
      case Size size -> {
        applySize(schema, size.min(), size.max());
        if (schema.getItems() == null && schema.getAdditionalProperties() == null) {
          notes.add(name + ": string length bounds approximate @Size in UTF-16 units");
        }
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

  private static void applySize(Schema<?> schema, int min, int max) {
    if (schema.getItems() != null) {
      schema.setMinItems(lowerBound(schema.getMinItems(), min));
      schema.setMaxItems(upperBound(schema.getMaxItems(), max));
    } else if (schema.getAdditionalProperties() != null) {
      schema.setMinProperties(lowerBound(schema.getMinProperties(), min));
      schema.setMaxProperties(upperBound(schema.getMaxProperties(), max));
    } else {
      // Each code point occupies one or two UTF-16 units in a Java String.
      schema.setMinLength(lowerBound(schema.getMinLength(), Math.ceilDiv(min, 2)));
      schema.setMaxLength(upperBound(schema.getMaxLength(), max));
    }
  }

  private static @Nullable Integer lowerBound(@Nullable Integer existing, int min) {
    if (min == 0) {
      return existing;
    }
    return Math.max(min, Objects.requireNonNullElse(existing, 0));
  }

  private static @Nullable Integer upperBound(@Nullable Integer existing, int max) {
    if (max == Integer.MAX_VALUE) {
      return existing;
    }
    return Math.min(max, Objects.requireNonNullElse(existing, Integer.MAX_VALUE));
  }

  private static void pattern(Schema<?> schema, String regex) {
    schema.addAllOfItem(new Schema<>().pattern(regex));
  }
}
