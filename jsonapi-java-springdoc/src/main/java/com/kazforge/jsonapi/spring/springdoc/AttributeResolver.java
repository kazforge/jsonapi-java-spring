package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use;
import com.kazforge.jsonapi.patch.PatchPresence;
import io.swagger.v3.core.converter.*;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Configuration.GroupsValidationStrategy;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.ModelCopy;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;
import jakarta.validation.metadata.CascadableDescriptor;
import jakarta.validation.metadata.ContainerElementTypeDescriptor;
import jakarta.validation.metadata.GroupConversionDescriptor;
import jakarta.validation.metadata.PropertyDescriptor;
import java.lang.annotation.Annotation;
import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.introspect.BeanPropertyDefinition;
import tools.jackson.databind.util.ClassUtil;

/** Give Swagger the validation groups in effect at each property it resolves. */
final class AttributeResolver extends ModelResolver {
  private final Validator validator;
  private final @Nullable PropertyDescriptor attribute;
  private final WireSchemas schemas;
  private final Set<String> variants;
  private final Use use;

  // Siblings can use the same DTO with different validation groups.
  private final Map<String, Set<Class<?>>> groupsByName = new HashMap<>();
  private Set<Class<?>> groups;
  private @Nullable JavaType owner;

  AttributeResolver(
      Validator validator,
      WireSchemas schemas,
      Set<String> variants,
      @Nullable PropertyDescriptor descriptor,
      Class<?>[] groups,
      Use use) {
    super(Json31.mapper());
    openapi31(true);
    this.validator = validator;
    this.schemas = schemas;
    this.variants = variants;
    this.use = use;
    var incoming = new HashSet<Class<?>>();
    for (var group : groups) {
      incoming.addAll(inherited(group));
    }
    this.attribute = descriptor;
    this.groups = incoming;
  }

  ModelConverterContext context() {
    var converters = new ArrayList<>(ModelConverters.getInstance(true).getConverters());
    converters.replaceAll(
        converter -> converter.getClass() == ModelResolver.class ? this : converter);
    return new ModelConverterContextImpl(converters);
  }

  @Override
  public @Nullable Schema<?> resolve(
      AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> next) {
    // Swagger resolves child properties synchronously in this per-attribute context.
    var parent = owner;
    var incoming = groups;
    try {
      owner = objectMapper().constructType(type.getType());
      boolean tracked = use == Use.TYPED_PATCH && owner.hasRawClass(PatchPresence.class);
      if (parent == null) {
        groups = childGroups(attribute, incoming);
      } else if ((tracked || !incoming.isEmpty())
          && !parent.isContainerType()
          && type.isSchemaProperty()) {
        var property = property(parent, type.getPropertyName());
        // Swagger applies @Schema after resolving the property. Leave replacements to it.
        if (tracked
            && property != null
            && Scalars.replacesSchema(Scalars.schema(property.getPrimaryMember()))) {
          return new Schema<>();
        }
        var descriptor = incoming.isEmpty() ? null : descriptor(parent, property);
        groups = childGroups(descriptor, incoming);
        if (tracked) {
          var constraints = Scalars.active(descriptor, true, incoming.toArray(Class<?>[]::new));
          return patchValue(type, owner.containedTypeOrUnknown(0), context, constraints);
        }
      }
      return super.resolve(type, context, next);
    } finally {
      owner = parent;
      groups = incoming;
    }
  }

  private @Nullable Schema<?> patchValue(
      AnnotatedType property,
      JavaType value,
      ModelConverterContext context,
      List<Annotation> constraints) {
    var type =
        new AnnotatedType(value)
            .resolveAsRef(property.isResolveAsRef())
            .ctxAnnotations(property.getCtxAnnotations());
    Schema<?> resolved = context.resolve(type);
    if (resolved == null) {
      return null;
    }
    // Siblings can share a cached value schema but have different constraints.
    var schema = ModelCopy.deepCopy(resolved);
    Scalars.applyConstraints(schema, constraints, property.getPropertyName(), schemas.notes);
    if (!Scalars.isNonNull(constraints)) {
      return Scalars.nullable(schema);
    }
    if (schema.getTypes() == null) {
      // An untyped schema accepts null. Keep any existing exclusions on the resolved schema.
      schema.addAllOfItem(new Schema<>().not(WireSchemas.typedSchema("null")));
    }
    return schema;
  }

  @Override
  @SuppressWarnings("rawtypes")
  protected boolean applyBeanValidatorAnnotations(
      BeanPropertyDefinition property,
      Schema schema,
      Annotation[] annotations,
      Schema parent,
      boolean applyNotNullAnnotations) {
    var descriptor =
        !groups.isEmpty() && owner != null && schema.getItems() != null
            ? descriptor(owner, property)
            : null;
    boolean tracked =
        use == Use.TYPED_PATCH
            && descriptor != null
            && descriptor.getElementClass() == PatchPresence.class;
    if (descriptor == null
        || (!tracked
            && property.getPrimaryMember() != null
            && schema.getItems().getItems() == null)) {
      return super.applyBeanValidatorAnnotations(
          property, schema, annotations, parent, applyNotNullAnnotations);
    }

    // Swagger reads only the first type argument, which is the list itself for PatchPresence.
    // Write-only properties have no serialization-side member to read at all.
    boolean updated =
        super.applyBeanValidatorAnnotations(schema, annotations, parent, applyNotNullAnnotations);
    if (Scalars.replacesItems(AnnotationsUtils.getArraySchemaAnnotation(annotations))
        || Scalars.replacesSchema(AnnotationsUtils.getSchemaAnnotation(annotations))) {
      return updated;
    }
    var items = Scalars.itemDescriptors(descriptor, tracked);
    return applyItemConstraints(schema.getItems(), items, property.getName()) || updated;
  }

  // Type-use constraints belong to the enclosing bean, independently of @Valid on the items.
  boolean applyItemConstraints(
      Schema<?> items, Set<ContainerElementTypeDescriptor> descriptors, String name) {
    var constraints = Scalars.active(descriptors, groups.toArray(Class<?>[]::new));
    for (var constraint : constraints) {
      if (constraint instanceof Size
          || constraint instanceof Pattern
          || constraint instanceof Min
          || constraint instanceof Max) {
        Scalars.apply(items, constraint, name, schemas.notes);
      } else {
        applyBeanValidatorAnnotations(items, new Annotation[] {constraint}, null, false);
      }
    }
    boolean updated = !constraints.isEmpty();
    if (items.getItems() != null) {
      for (var descriptor : descriptors) {
        var nested = descriptor.getConstrainedContainerElementTypes();
        updated = applyItemConstraints(items.getItems(), nested, name) || updated;
      }
    }
    return updated;
  }

  private @Nullable PropertyDescriptor descriptor(
      JavaType parent, @Nullable BeanPropertyDefinition property) {
    if (property == null) {
      return null;
    }
    return validator
        .getConstraintsForClass(parent.getRawClass())
        .getConstraintsForProperty(property.getInternalName());
  }

  private @Nullable BeanPropertyDefinition property(JavaType parent, String name) {
    var properties = properties(parent, use);
    Optional<BeanPropertyDefinition> match = Optional.empty();
    if (use != Use.RESOURCE_WRITE) {
      // Swagger reports serialization wire names; resolve them to the logical property first.
      match =
          properties(parent, Use.RESOURCE_WRITE).stream()
              .filter(property -> property.getName().equals(name))
              .map(BeanPropertyDefinition::getInternalName)
              .flatMap(internalName ->
                  properties.stream()
                      .filter(property -> property.getInternalName().equals(internalName)))
              .findFirst();
    }
    if (match.isEmpty()) {
      match = properties.stream().filter(property -> property.getName().equals(name)).findFirst();
    }
    return match.orElse(null);
  }

  private List<BeanPropertyDefinition> properties(JavaType type, Use model) {
    var mapper = objectMapper();
    var context =
        model == Use.RESOURCE_WRITE
            ? mapper._serializationContext()
            : mapper._deserializationContext();
    return context.introspectBeanDescription(type).findProperties();
  }

  @Override
  protected @Nullable String decorateModelName(AnnotatedType type, @Nullable String originalName) {
    var name = super.decorateModelName(type, originalName);
    if (name == null || name.isBlank()) {
      return name;
    }
    var previous = groupsByName.putIfAbsent(name, groups);
    if (variants.contains(name) || (previous != null && !previous.equals(groups))) {
      return "JsonApi." + name + "." + schemas.attributeRole(roleGroups());
    }
    return name;
  }

  // Keep a selected group's name when it accounts for the entire set, including its parents.
  private Class<?>[] roleGroups() {
    for (var group : groups) {
      if (groups.size() > 1 && groups.equals(Set.copyOf(inherited(group)))) {
        return new Class<?>[] {group};
      }
    }
    return groups.toArray(Class<?>[]::new);
  }

  @Override
  protected GroupsValidationStrategy resolveGroupsValidationStrategy() {
    if (groups.isEmpty()) {
      return GroupsValidationStrategy.NEVER;
    }
    return groups.contains(Default.class)
        ? GroupsValidationStrategy.DEFAULT
        : GroupsValidationStrategy.NEVER_IF_NO_CONTEXT;
  }

  @Override
  @SuppressWarnings("rawtypes")
  protected Set<Class> resolveValidationInvocationGroups(Map<String, Annotation> annotations) {
    return new HashSet<>(groups);
  }

  private static List<Class<?>> inherited(Class<?> group) {
    return ClassUtil.findRawSuperTypes(group, Object.class, true);
  }

  private static Set<Class<?>> childGroups(
      @Nullable PropertyDescriptor property, Set<Class<?>> groups) {
    if (property == null || groups.isEmpty()) {
      return Set.of();
    }
    // Follow the value path even when only the innermost element has @Valid.
    CascadableDescriptor value = property;
    var elements = property.getConstrainedContainerElementTypes();
    while (!elements.isEmpty()) {
      var element =
          elements.stream().filter(AttributeResolver::isValueElement).findFirst().orElse(null);
      if (element == null) {
        return Set.of();
      }
      value = element;
      elements = element.getConstrainedContainerElementTypes();
      if (!elements.isEmpty() && element.isCascaded()) {
        groups = convertedGroups(element, groups);
      }
    }
    return value.isCascaded() ? convertedGroups(value, groups) : Set.of();
  }

  private static boolean isValueElement(ContainerElementTypeDescriptor element) {
    // Intermediate descriptors for scalar constraints can omit the container class.
    var container = element.getContainerClass();
    if (container != null && container.isArray()) {
      return element.getTypeArgumentIndex() == null;
    }
    int valueIndex = container != null && Map.class.isAssignableFrom(container) ? 1 : 0;
    return Objects.equals(element.getTypeArgumentIndex(), valueIndex);
  }

  private static Set<Class<?>> convertedGroups(CascadableDescriptor cascade, Set<Class<?>> groups) {
    var conversions = cascade.getGroupConversions();
    if (conversions.isEmpty()) {
      return groups;
    }
    // Inherited groups enter the cascade separately. Only a converted target expands again.
    var result = new HashSet<Class<?>>();
    for (var group : groups) {
      var target =
          conversions.stream()
              .filter(conversion -> conversion.getFrom() == group)
              .map(GroupConversionDescriptor::getTo)
              .findFirst();
      result.addAll(target.map(AttributeResolver::inherited).orElseGet(() -> List.of(group)));
    }
    return result;
  }
}
