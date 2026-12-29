package com.kazforge.jsonapi.spring.springdoc;

import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use;
import io.swagger.v3.core.converter.*;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Configuration.GroupsValidationStrategy;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.media.Schema;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;
import jakarta.validation.metadata.CascadableDescriptor;
import jakarta.validation.metadata.GroupConversionDescriptor;
import jakarta.validation.metadata.PropertyDescriptor;
import java.lang.annotation.Annotation;
import java.util.*;
import java.util.stream.Stream;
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
      if (parent == null) {
        groups = childGroups(attribute, incoming);
      } else if (!groups.isEmpty() && !parent.isContainerType() && type.isSchemaProperty()) {
        groups = childGroups(property(parent, type.getPropertyName()), incoming);
      }
      owner = objectMapper().constructType(type.getType());
      return super.resolve(type, context, next);
    } finally {
      owner = parent;
      groups = incoming;
    }
  }

  @Override
  @SuppressWarnings("rawtypes")
  protected boolean applyBeanValidatorAnnotations(
      BeanPropertyDefinition property,
      Schema schema,
      Annotation[] annotations,
      Schema parent,
      boolean applyNotNullAnnotations) {
    if (groups.isEmpty()
        || owner == null
        || schema.getItems() == null
        || property.getPrimaryMember() != null) {
      return super.applyBeanValidatorAnnotations(
          property, schema, annotations, parent, applyNotNullAnnotations);
    }

    // Swagger cannot read item annotations from the serialization side of a write-only property.
    boolean updated =
        super.applyBeanValidatorAnnotations(schema, annotations, parent, applyNotNullAnnotations);
    if (Scalars.replacesItems(AnnotationsUtils.getArraySchemaAnnotation(annotations))) {
      return updated;
    }
    var descriptor =
        validator
            .getConstraintsForClass(owner.getRawClass())
            .getConstraintsForProperty(property.getInternalName());
    var constraints = Scalars.active(descriptor, true, groups.toArray(Class<?>[]::new));
    applyItemConstraints(schema.getItems(), constraints, property.getName());
    return updated || !constraints.isEmpty();
  }

  // Type-use constraints belong to the enclosing bean, independently of @Valid on the items.
  void applyItemConstraints(Schema<?> items, List<Annotation> constraints, String name) {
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
  }

  private @Nullable PropertyDescriptor property(JavaType parent, String name) {
    var bean = validator.getConstraintsForClass(parent.getRawClass());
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
    return match
        .map(property -> bean.getConstraintsForProperty(property.getInternalName()))
        .orElse(null);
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
    int valueIndex = Map.class.isAssignableFrom(property.getElementClass()) ? 1 : 0;
    var cascade =
        Stream.<CascadableDescriptor>concat(
                Stream.of(property),
                property.getConstrainedContainerElementTypes().stream()
                    .filter(element -> Objects.equals(element.getTypeArgumentIndex(), valueIndex)))
            .filter(CascadableDescriptor::isCascaded)
            .findFirst();
    if (cascade.isEmpty()) {
      return Set.of();
    }
    var conversions = cascade.get().getGroupConversions();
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
