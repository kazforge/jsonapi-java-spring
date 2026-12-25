package com.kazforge.jsonapi.spring.springdoc;

import static com.kazforge.jsonapi.core.model.JsonApiMembers.ERRORS;
import static com.kazforge.jsonapi.core.model.JsonApiMembers.LINKS;
import static com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use.*;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.jackson3.Jackson3JsonApi;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Linkage;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use;
import com.kazforge.jsonapi.representation.RepresentationSelection;
import com.kazforge.jsonapi.spring.webmvc.document.*;
import com.kazforge.jsonapi.spring.webmvc.internal.LinkageBody;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.ModelCopy;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.lang.reflect.Type;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeanUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.web.bind.annotation.BindParam;
import tools.jackson.databind.JsonNode;

/** A per-operation projection. All nodes we modify are owned by this operation. */
final class WireSchemas {
  private static final String OBJECT_TYPE = "object";
  private static final String STRING_TYPE = "string";
  private static final String SCHEMA_REF = "#/components/schemas/";
  private static final Schema<?> ERROR_DOCUMENT = errorDocument();
  private static final Pattern COMPONENT_KEY = Pattern.compile("[a-zA-Z0-9._-]+");

  final Set<String> notes = new LinkedHashSet<>();
  private final JsonApi runtime;
  private final Validator validator;
  private final SchemaNames names;
  private final Components components;
  private final Components additions = new Components();
  private @Nullable String errorName;

  WireSchemas(JsonApi runtime, Validator validator, Components components, SchemaNames names) {
    this.runtime = runtime;
    this.validator = validator;
    this.components = components;
    this.names = names;
  }

  // Commit only new definitions once the entire operation is supported.
  void publish() {
    if (additions.getSchemas() == null) {
      return;
    }
    if (components.getSchemas() == null) {
      components.setSchemas(additions.getSchemas());
    } else {
      additions.getSchemas().forEach(components.getSchemas()::putIfAbsent);
    }
  }

  ResourceDescription resolve(ResolvableType type, Use use) {
    Class<?> model = type.toClass();
    if (type.hasGenerics()) {
      throw new UnsupportedOperationException("Use concrete DTO classes");
    }
    if (!(runtime instanceof Jackson3JsonApi jackson)) {
      throw new UnsupportedOperationException("Requires Jackson 3 mapping descriptions");
    }
    return jackson
        .describe(model, use)
        .orElseThrow(() ->
            new UnsupportedOperationException(
                "No resolved " + use + " mapping for " + model.getSimpleName()));
  }

  void query(List<Parameter> parameters, MethodParameter input, Set<String> hiddenNames) {
    if (hidden(input)) {
      return;
    }
    var model = input.getParameterType();
    var constructor = BeanUtils.getResolvableConstructor(model);
    var fields = model.getRecordComponents();
    var bean =
        input.hasParameterAnnotation(Valid.class) ? validator.getConstraintsForClass(model) : null;
    for (int i = 0; i < constructor.getParameterCount(); i++) {
      // Like MVC, prefer the canonical constructor's annotation over the record field.
      var binding =
          fields == null
              ? new MethodParameter(constructor, i)
              : MethodParameter.forFieldAwareConstructor(constructor, i, fields[i].getName());
      var key = binding.getParameterAnnotation(BindParam.class);
      if (key == null) {
        continue;
      }
      if (hiddenNames.contains(key.value()) || hidden(binding)) {
        // Springdoc may leave a named parameter without a schema for an @Operation declaration.
        parameters.removeIf(p -> "query".equals(p.getIn()) && key.value().equals(p.getName()));
      } else {
        var property =
            bean == null ? null : bean.getConstraintsForProperty(binding.getParameter().getName());
        var parameter = queryParameter(parameters, key.value());
        var local = new Components().schemas(new LinkedHashMap<>());
        Scalars.query(parameter, binding, property, local, notes);
        local.getSchemas().forEach((name, schema) -> queryComponent(parameter, name, schema));
      }
    }
  }

  private void queryComponent(Parameter parameter, String name, Schema<?> schema) {
    if (!hasComponentConflict(name, schema)) {
      additions.addSchemas(name, schema);
      return;
    }
    // Springdoc returns previously resolved models too. Inline the conflicting enum
    // only where the parameter or its items actually reference it.
    Schema<?> query = parameter.getSchema();
    var reference = SCHEMA_REF + name;
    if (reference.equals(query.get$ref())) {
      parameter.setSchema(schema);
    } else if (query.getItems() != null && reference.equals(query.getItems().get$ref())) {
      query.setItems(schema);
    }
  }

  // Swagger resolution also returns unrelated cached models. Publish just this property's refs.
  private Schema<?> stageAttribute(Schema<?> property, Components local) {
    var definitions = local.getSchemas();
    if (definitions == null) {
      return property;
    }
    property = inlineConflictingAttribute(property, local);
    var pending = new ArrayDeque<Schema<?>>();
    var seen = new HashSet<String>();
    pending.add(property);
    while (!pending.isEmpty()) {
      for (var name : referencedComponents(pending.remove())) {
        var nested = definitions.get(name);
        if (nested == null || !seen.add(name)) {
          continue;
        }
        if (hasComponentConflict(name, nested)) {
          throw new UnsupportedOperationException("Conflicting attribute component: " + name);
        }
        additions.addSchemas(name, nested);
        pending.add(nested);
      }
    }
    return property;
  }

  private static List<String> referencedComponents(Schema<?> schema) {
    return Json31.mapper().valueToTree(schema).findValues("$ref").stream()
        .map(JsonNode::asString)
        .filter(path -> path.startsWith(SCHEMA_REF))
        .map(path -> path.substring(SCHEMA_REF.length()))
        .toList();
  }

  private Schema<?> inlineConflictingAttribute(Schema<?> property, Components local) {
    var reference = property.get$ref();
    if (reference == null || !reference.startsWith(SCHEMA_REF)) {
      return property;
    }
    var name = reference.substring(SCHEMA_REF.length());
    var definition = local.getSchemas().get(name);
    if (definition == null || !hasComponentConflict(name, definition)) {
      return property;
    }
    // Preserve the property's annotations while substituting its actual value shape.
    var inline = ModelCopy.deepCopy(property);
    inline.set$ref(null);
    inline.addAllOfItem(definition);
    return inline;
  }

  private boolean hasComponentConflict(String name, Schema<?> schema) {
    return conflicts(components, name, schema) || conflicts(additions, name, schema);
  }

  private static boolean conflicts(Components components, String name, Schema<?> schema) {
    var schemas = components.getSchemas();
    var existing = schemas == null ? null : schemas.get(name);
    return existing != null && !existing.equals(schema);
  }

  private static boolean hidden(MethodParameter parameter) {
    var declaration =
        parameter.getParameterAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
    return declaration != null && declaration.hidden();
  }

  private static Parameter queryParameter(List<Parameter> parameters, String name) {
    for (var parameter : parameters) {
      if ("query".equals(parameter.getIn()) && name.equals(parameter.getName())) {
        return parameter;
      }
    }
    var added = new QueryParameter().name(name);
    parameters.add(added);
    return added;
  }

  Schema<Object> request(ResourceDescription description, MethodParameter input, boolean allowId) {
    var resource = resource(description, input.getParameterType(), input, allowId);
    var role = description.use() == CREATE_READ ? "Create" : "Patch";
    var name = names.component(input.getParameterType(), role);
    if (description.use() == CREATE_READ && !allowId) {
      name += ".ServerId";
    }
    var groups =
        Arrays.stream(Scalars.validationGroups(input))
            .map(names::typeName)
            .distinct()
            .sorted()
            .collect(Collectors.joining("-"));
    if (!groups.isEmpty()) {
      name += ".Group-" + groups;
    }
    return named(name + "Document", document(named(name + "Resource", resource.schema())));
  }

  Schema<Object> response(ResolvableType type) {
    boolean nullable = type.resolve() == JsonApiNullableResponse.class;
    boolean envelope = nullable || type.resolve() == JsonApiResponse.class;
    if (envelope) {
      type = type.getGeneric(0);
    }
    boolean many = type.as(Iterable.class) != ResolvableType.NONE;
    if (nullable && (many || type.isArray())) {
      throw new UnsupportedOperationException("Nullable responses require a single resource");
    }
    if (many) {
      type = type.as(Iterable.class).getGeneric(0);
    }
    var description = resolve(type, RESOURCE_WRITE);
    var root = resource(description, type.toClass(), null, true);
    var item = root.schema();
    if (nullable) {
      item.addType("null");
    }
    var name = names.component(type.toClass(), "Response");
    var itemRef = named(name + (nullable ? "NullableResource" : "Resource"), item);
    var document = document(many ? array(itemRef) : itemRef);
    if (envelope) {
      document.addProperty(LINKS, links());
      document.addProperty("meta", typedSchema(OBJECT_TYPE));
      notes.add("Envelope members are optional. Link names and metadata are application-defined.");
    }
    var included = includedResources(type.toClass(), root);
    if (!included.isEmpty()) {
      var choices = new Schema<>();
      included.forEach(choices::addOneOfItem);
      document.addProperty("included", array(included.size() == 1 ? included.getFirst() : choices));
    }
    var cardinality = cardinality(many, nullable);
    return named(name + cardinality + (envelope ? "Envelope" : "") + "Document", document);
  }

  private Schema<Object> named(String name, Schema<Object> schema) {
    if (!COMPONENT_KEY.matcher(name).matches()
        || conflicts(components, name, schema)
        || conflicts(additions, name, schema)) {
      // Keep the wire schema inline if the name is not an OpenAPI key or belongs to the app.
      return schema;
    }
    additions.addSchemas(name, schema);
    return ref(name);
  }

  private record Resource(Schema<Object> schema, List<Linkage> relationships) {}

  private List<Schema<Object>> includedResources(Class<?> model, Resource root) {
    // Check each path with the same runtime MVC uses. Visit a type at its shallowest allowed depth.
    record Path(Resource source, String prefix) {}
    var included = new LinkedHashMap<String, Schema<Object>>();
    var pending = new ArrayDeque<Path>();
    pending.add(new Path(root, ""));
    while (!pending.isEmpty()) {
      var path = pending.remove();
      for (var link : path.source().relationships()) {
        var name = path.prefix() + link.name();
        if (included.containsKey(link.targetType()) || !allowsInclude(model, name)) {
          continue;
        }
        var target = Objects.requireNonNull(link.writeTarget());
        var description = resolve(ResolvableType.forClass(target), RESOURCE_WRITE);
        var related = resource(description, target, null, true);
        included.put(
            link.targetType(),
            named(names.component(target, "ResponseResource"), related.schema()));
        pending.add(new Path(related, name + "."));
      }
    }
    return List.copyOf(included.values());
  }

  private boolean allowsInclude(Class<?> model, String name) {
    try {
      runtime
          .resources()
          .validateRepresentation(model, RepresentationSelection.builder().include(name).build());
      return true;
    } catch (JsonApiMappingException ex) {
      if ("include".equals(ex.parameterName())) {
        return false;
      }
      throw ex;
    }
  }

  private Resource resource(
      ResourceDescription description,
      Class<?> model,
      @Nullable MethodParameter input,
      boolean allowId) {
    boolean patch = description.use() == TYPED_PATCH;
    boolean create = description.use() == CREATE_READ;
    var result = typedSchema(OBJECT_TYPE);
    result.addProperty("type", literal(description.resourceType())).addRequiredItem("type");
    // Client ID policy applies even when the DTO has no mapped identity.
    if (!create || allowId) {
      result.addProperty("id", typedSchema(STRING_TYPE));
    } else {
      result.setNot(new Schema<>().required(List.of("id")));
    }
    if (!create) {
      result.addRequiredItem("id");
    }
    var properties = new Scalars(model, input, validator, notes);
    var attributes = typedSchema(OBJECT_TYPE);
    for (var attribute : description.attributes()) {
      properties.addAttribute(attributes, attribute, this::stageAttribute);
    }
    if (attributes.getRequired() != null) {
      result.addRequiredItem("attributes");
    }
    var visible =
        description.relationships().stream()
            .filter(link -> properties.visible(link.name()))
            .toList();
    var relationships = projectRelationships(visible, properties, patch);
    if (relationships.getRequired() != null) {
      result.addRequiredItem("relationships");
    }
    if (patch) {
      result.setNot(new Schema<>().required(List.of("meta")));
      attributes.setAdditionalProperties(false);
      relationships.setAdditionalProperties(false);
    }
    if (attributes.getProperties() != null || patch) {
      result.addProperty("attributes", attributes);
    }
    if (!visible.isEmpty() || patch) {
      result.addProperty("relationships", relationships);
    }
    return new Resource(result, visible);
  }

  private static Schema<Object> projectRelationships(
      List<Linkage> links, Scalars properties, boolean patch) {
    var relationships = typedSchema(OBJECT_TYPE);
    for (var relationship : links) {
      var constraints = properties.linkageConstraints(relationship, patch);
      boolean nonNull = Scalars.isNonNull(constraints);
      if (!patch && properties.required(relationship.name(), nonNull)) {
        relationships.addRequiredItem(relationship.name());
      }
      var id = identifier(literal(relationship.targetType()), !relationship.toMany() && !nonNull);
      id.setAdditionalProperties(false);
      var data = id;
      if (relationship.toMany()) {
        data = array(id);
        properties.applyLinkageBounds(data, constraints, relationship.name());
      }
      var rel = dataObject(data);
      if (patch) {
        rel.setNot(new Schema<>().required(List.of("meta")));
      }
      relationships.addProperty(relationship.name(), rel);
    }
    return relationships;
  }

  Schema<Object> errors() {
    if (errorName != null) {
      return ref(errorName);
    }
    var shared = components.getSchemas();
    String name = "JsonApi.ErrorDocument";
    int suffix = 2;
    while (shared != null && shared.containsKey(name)) {
      if (ERROR_DOCUMENT.equals(shared.get(name))) {
        break;
      }
      name = "JsonApi.ErrorDocument" + suffix++;
    }
    if (shared == null || !shared.containsKey(name)) {
      additions.addSchemas(name, ModelCopy.deepCopy(ERROR_DOCUMENT));
    }
    errorName = name;
    return ref(name);
  }

  private static Schema<Object> ref(String name) {
    Schema<Object> ref = new Schema<>();
    ref.set$ref(SCHEMA_REF + name);
    return ref;
  }

  // Core flattens additional members and envelope values when writing ErrorObject.
  private static Schema<?> errorDocument() {
    var source = typedSchema(OBJECT_TYPE);
    for (String key : List.of("pointer", "parameter", "header")) {
      source.addProperty(key, typedSchema(STRING_TYPE));
    }
    var error = typedSchema(OBJECT_TYPE);
    for (String key : List.of("id", "status", "code", "title", "detail")) {
      error.addProperty(key, typedSchema(STRING_TYPE));
    }
    error.addProperty("source", source);
    error.addProperty(LINKS, links());
    error.addProperty("meta", typedSchema(OBJECT_TYPE));
    for (String key : error.getProperties().keySet()) {
      error.addAnyOfItem(new Schema<>().required(List.of(key)));
    }
    var result = typedSchema(OBJECT_TYPE);
    result.addProperty(ERRORS, array(error)).addRequiredItem(ERRORS);
    result.addProperty(LINKS, links());
    result.addProperty("meta", typedSchema(OBJECT_TYPE));
    result.addProperty("jsonapi", typedSchema(OBJECT_TYPE));
    result.setNot(
        new Schema<>()
            .anyOf(
                List.of(
                    new Schema<>().required(List.of("data")),
                    new Schema<>().required(List.of("included")))));
    return result;
  }

  private static Schema<?> links() {
    var links = typedSchema(OBJECT_TYPE);
    links.setAdditionalProperties(typedSchema(STRING_TYPE, OBJECT_TYPE, "null"));
    return links;
  }

  Schema<Object> linkage(Type type) {
    boolean many = LinkageBody.isIdentifierList(type);
    boolean nullable = type == JsonApiToOneRelationship.class;
    if (!many && !nullable && type != ResourceIdentifier.class) {
      throw new UnsupportedOperationException("Unsupported relationship response");
    }
    var id = identifier(typedSchema(STRING_TYPE), nullable);
    id.addPatternProperty("^@", new Schema<>());
    id.setAdditionalProperties(false);
    id.addProperty("lid", typedSchema(STRING_TYPE));
    id.addProperty("meta", typedSchema(OBJECT_TYPE));
    var item = named(nullable ? "JsonApi.NullableIdentifier" : "JsonApi.Identifier", id);
    var cardinality = cardinality(many, nullable);
    return named("JsonApi." + cardinality + "LinkageDocument", document(many ? array(item) : item));
  }

  private static String cardinality(boolean many, boolean nullable) {
    if (many) {
      return "Collection";
    }
    return nullable ? "Nullable" : "";
  }

  private static Schema<Object> identifier(Schema<?> type, boolean nullable) {
    var id = typedSchema(OBJECT_TYPE);
    if (nullable) {
      id.addType("null");
    }
    id.addProperty("type", type).addRequiredItem("type");
    id.addProperty("id", typedSchema(STRING_TYPE)).addRequiredItem("id");
    return id;
  }

  private static Schema<Object> document(Schema<?> data) {
    var document = dataObject(data);
    document.setNot(new Schema<>().required(List.of(ERRORS)));
    return document;
  }

  private static Schema<Object> dataObject(Schema<?> data) {
    var document = typedSchema(OBJECT_TYPE);
    document.addProperty("data", data).addRequiredItem("data");
    return document;
  }

  private static Schema<Object> array(Schema<?> item) {
    var array = typedSchema("array");
    array.setItems(item);
    return array;
  }

  private static Schema<Object> literal(String name) {
    var type = typedSchema(STRING_TYPE);
    type.setEnum(List.of(name));
    return type;
  }

  static Schema<Object> typedSchema(String... kinds) {
    Schema<Object> schema = new Schema<>();
    schema.setTypes(new LinkedHashSet<>(List.of(kinds)));
    return schema;
  }
}
