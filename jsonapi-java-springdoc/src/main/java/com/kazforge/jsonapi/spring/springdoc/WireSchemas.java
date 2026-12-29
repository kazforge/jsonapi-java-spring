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
import com.kazforge.jsonapi.query.JsonApiQuery;
import com.kazforge.jsonapi.representation.RepresentationSelection;
import com.kazforge.jsonapi.spring.webmvc.document.*;
import com.kazforge.jsonapi.spring.webmvc.internal.LinkageBody;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeanUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.web.bind.annotation.BindParam;

/** A per-operation projection. All nodes we modify are owned by this operation. */
final class WireSchemas {
  private static final String OBJECT_TYPE = "object";
  private static final String STRING_TYPE = "string";
  private static final String SCHEMA_REF = "#/components/schemas/";
  private static final Pattern COMPONENT_KEY = Pattern.compile("[a-zA-Z0-9._-]+");

  final Set<String> notes = new LinkedHashSet<>();
  private final JsonApi runtime;
  private final Validator validator;
  private final SchemaNames names;
  private final Components components;
  private final Components additions = new Components();
  private final Set<String> standardQueryNames = new LinkedHashSet<>();
  private boolean collectionResponse;
  private @Nullable String errorName;
  private @Nullable String linkObjectName;

  WireSchemas(JsonApi runtime, Validator validator, Components components, SchemaNames names) {
    this.runtime = runtime;
    this.validator = validator;
    this.components = components;
    this.names = names;
  }

  WireSchemas queriesOnly() {
    var queries = new WireSchemas(runtime, validator, components, names);
    queries.collectionResponse = collectionResponse;
    queries.standardQueryNames.addAll(standardQueryNames);
    return queries;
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
      var parameter = boundQueryParameter(parameters, binding, hiddenNames);
      if (parameter == null) {
        continue;
      }
      var property =
          bean == null ? null : bean.getConstraintsForProperty(binding.getParameter().getName());
      var local = new Components().schemas(new LinkedHashMap<>());
      Scalars.query(parameter, binding, property, local, notes);
      local.getSchemas().forEach((name, schema) -> queryComponent(parameter, name, schema));
    }
  }

  private @Nullable Parameter boundQueryParameter(
      List<Parameter> parameters, MethodParameter binding, Set<String> hiddenNames) {
    if (binding.getParameterType() == JsonApiQuery.class) {
      addSort(binding);
      return null;
    }
    var key = binding.getParameterAnnotation(BindParam.class);
    if (key == null) {
      return null;
    }
    return queryParameter(
        parameters, key.value(), hiddenNames.contains(key.value()) || hidden(binding));
  }

  void addSort(MethodParameter input) {
    if (collectionResponse && !hidden(input)) {
      standardQueryNames.add("sort");
    }
  }

  void standardQueries(List<Parameter> parameters, Set<String> hiddenNames) {
    for (var name : standardQueryNames) {
      var parameter = queryParameter(parameters, name, hiddenNames.contains(name));
      if (parameter == null || parameter.getSchema() != null || parameter.getContent() != null) {
        continue;
      }
      parameter.schema(array(typedSchema(STRING_TYPE)));
      if (parameter.getStyle() == null) {
        parameter.style(Parameter.StyleEnum.FORM);
      }
      if (parameter.getExplode() == null) {
        parameter.explode(false);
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

  Set<String> stageAttribute(ModelConverterContext context, ModelConverterContext nativeModels) {
    var conflicts = new HashSet<String>();
    var definitions = context.getDefinedModels();
    for (var entry : definitions.entrySet()) {
      var name = entry.getKey();
      var schema = entry.getValue();
      var original = nativeModels.getDefinedModels().get(name);
      if (hasComponentConflict(name, schema) || (original != null && !original.equals(schema))) {
        conflicts.add(name);
      }
    }
    if (conflicts.isEmpty()) {
      definitions.forEach(additions::addSchemas);
    }
    return conflicts;
  }

  String attributeRole(Class<?>[] groups) {
    return groups.length == 0 ? "Unvalidated" : "Group-" + names.groups(groups);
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

  private @Nullable Parameter queryParameter(
      List<Parameter> parameters, String name, boolean hidden) {
    if (hidden) {
      // Springdoc may leave a named parameter without a schema for an @Operation declaration.
      parameters.removeIf(parameter -> matchesQuery(parameter, name));
      return null;
    }
    for (var parameter : parameters) {
      if (matchesQuery(parameter, name)) {
        return parameter.get$ref() == null ? parameter : null;
      }
    }
    var added = new QueryParameter().name(name);
    parameters.add(added);
    return added;
  }

  private boolean matchesQuery(Parameter parameter, String name) {
    var declaration = PathParameters.resolve(components, parameter);
    return "query".equals(declaration.getIn()) && name.equals(declaration.getName());
  }

  Schema<Object> request(ResourceDescription description, MethodParameter input, boolean allowId) {
    var resource = resource(description, input.getParameterType(), input);
    var role = description.use() == CREATE_READ ? "Create" : "Patch";
    var name = names.component(input.getParameterType(), role);
    if (description.use() == CREATE_READ && !allowId) {
      name += ".ServerId";
    }
    var groups = names.groups(Scalars.validationGroups(input));
    if (!groups.isEmpty()) {
      name += ".Group-" + groups;
    }
    return named(
        name + "Document", document(named(name + "Resource", resourceSchema(resource, allowId))));
  }

  static boolean isEnvelope(ResolvableType type) {
    return type.resolve() == JsonApiNullableResponse.class
        || type.resolve() == JsonApiResponse.class;
  }

  // Discover query capabilities even when the application supplies its own response schema.
  Supplier<Schema<?>> response(ResolvableType type) {
    boolean nullable = type.resolve() == JsonApiNullableResponse.class;
    boolean envelope = isEnvelope(type);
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
    var root = resource(resolve(type, RESOURCE_WRITE), type.toClass(), null);
    var included = includedResources(root);
    collectionResponse = many;
    addFieldset(root);
    included.forEach(this::addFieldset);
    if (!included.isEmpty()) {
      standardQueryNames.add("include");
    }
    return () -> responseDocument(root, included, many, nullable, envelope);
  }

  private void addFieldset(Resource resource) {
    standardQueryNames.add("fields[" + resource.description().resourceType() + "]");
  }

  private Schema<Object> responseDocument(
      Resource root, List<Resource> included, boolean many, boolean nullable, boolean envelope) {
    var item = resourceSchema(root, true);
    if (nullable) {
      item.addType("null");
    }
    var name = names.component(root.model(), "Response");
    var itemRef = named(name + (nullable ? "NullableResource" : "Resource"), item);
    var document = document(many ? array(itemRef) : itemRef);
    if (envelope) {
      document.addProperty(LINKS, links());
      document.addProperty("meta", typedSchema(OBJECT_TYPE));
      notes.add("Envelope members are optional. Link names and metadata are application-defined.");
    }
    if (!included.isEmpty()) {
      var choices = new Schema<>();
      for (var related : included) {
        choices.addOneOfItem(
            named(
                names.component(related.model(), "ResponseResource"),
                resourceSchema(related, true)));
      }
      document.addProperty(
          "included", array(included.size() == 1 ? choices.getOneOf().getFirst() : choices));
    }
    var cardinality = cardinality(many, nullable);
    return named(name + cardinality + (envelope ? "Envelope" : "") + "Document", document);
  }

  private Schema<Object> named(String name, Schema<Object> schema) {
    if (!COMPONENT_KEY.matcher(name).matches() || hasComponentConflict(name, schema)) {
      // Keep the wire schema inline if the name is not an OpenAPI key or belongs to the app.
      return schema;
    }
    additions.addSchemas(name, schema);
    return ref(name);
  }

  private record Resource(
      Class<?> model,
      ResourceDescription description,
      Scalars properties,
      List<Linkage> relationships) {}

  private List<Resource> includedResources(Resource root) {
    // Check each path with the same runtime MVC uses. Visit a type at its shallowest allowed depth.
    record Path(Resource source, String prefix) {}
    var included = new LinkedHashMap<String, Resource>();
    var pending = new ArrayDeque<Path>();
    pending.add(new Path(root, ""));
    while (!pending.isEmpty()) {
      var path = pending.remove();
      for (var link : path.source().relationships()) {
        var name = path.prefix() + link.name();
        if (included.containsKey(link.targetType()) || !allowsInclude(root.model(), name)) {
          continue;
        }
        var target = Objects.requireNonNull(link.writeTarget());
        var description = resolve(ResolvableType.forClass(target), RESOURCE_WRITE);
        var related = resource(description, target, null);
        included.put(link.targetType(), related);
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
      ResourceDescription description, Class<?> model, @Nullable MethodParameter input) {
    var properties = new Scalars(model, description.use(), input, validator, this);
    var visible =
        description.relationships().stream()
            .filter(link -> properties.visible(link.name()))
            .toList();
    return new Resource(model, description, properties, visible);
  }

  private Schema<Object> resourceSchema(Resource resource, boolean allowId) {
    var description = resource.description();
    boolean patch = description.use() == TYPED_PATCH;
    boolean create = description.use() == CREATE_READ;
    var result = typedSchema(OBJECT_TYPE);
    result.addProperty("type", literal(description.resourceType())).addRequiredItem("type");
    // Client ID policy applies even when the DTO has no mapped identity.
    if (!create || allowId) {
      result.addProperty("id", Scalars.identifier(resource.model(), description));
    } else {
      result.setNot(new Schema<>().required(List.of("id")));
    }
    if (!create) {
      result.addRequiredItem("id");
    }
    var properties = resource.properties();
    var attributes = typedSchema(OBJECT_TYPE);
    for (var attribute : description.attributes()) {
      properties.addAttribute(attributes, attribute);
    }
    if (attributes.getRequired() != null) {
      result.addRequiredItem("attributes");
    }
    var visible = resource.relationships();
    if (description.use() == RESOURCE_WRITE) {
      result.addProperty(LINKS, links());
    }
    var relationships = projectRelationships(visible, properties, description.use());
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
    return result;
  }

  private Schema<Object> projectRelationships(List<Linkage> linkages, Scalars properties, Use use) {
    boolean patch = use == TYPED_PATCH;
    var relationships = typedSchema(OBJECT_TYPE);
    for (var relationship : linkages) {
      var constraints = properties.linkageConstraints(relationship, patch);
      boolean nonNull = Scalars.isNonNull(constraints);
      if (!patch && properties.required(relationship.name(), nonNull)) {
        relationships.addRequiredItem(relationship.name());
      }
      var id =
          identifier(
              literal(relationship.targetType()),
              targetId(relationship, use),
              !relationship.toMany() && !nonNull);
      id.setAdditionalProperties(false);
      var data = id;
      if (relationship.toMany()) {
        data = array(id);
        properties.applyLinkageBounds(data, constraints, relationship.name());
      }
      var rel = dataObject(data);
      if (use == RESOURCE_WRITE) {
        rel.addProperty(LINKS, links());
      } else if (patch) {
        rel.setNot(new Schema<>().required(List.of("meta")));
      }
      relationships.addProperty(relationship.name(), rel);
    }
    return relationships;
  }

  private Schema<?> targetId(Linkage relationship, Use use) {
    var target = relationship.targetHint();
    if (target == null) {
      return typedSchema(STRING_TYPE);
    }
    // Core reads references through the target's create mapping, including on typed PATCH.
    var targetUse = use == RESOURCE_WRITE ? RESOURCE_WRITE : CREATE_READ;
    ResourceDescription description;
    try {
      description = resolve(ResolvableType.forClass(target), targetUse);
    } catch (JsonApiMappingException
        | IllegalArgumentException
        | UnsupportedOperationException ignored) {
      // An unavailable target mapping does not invalidate the source's linkage.
      return typedSchema(STRING_TYPE);
    }
    return Scalars.identifier(target, description);
  }

  Schema<Object> errors() {
    if (errorName == null) {
      errorName = sharedComponent("JsonApi.ErrorDocument", name -> errorDocument());
    }
    return ref(errorName);
  }

  // Recursive references must use the final name if the application reserved the default.
  private String sharedComponent(String base, Function<String, Schema<?>> definition) {
    String name = base;
    int suffix = 2;
    var schema = definition.apply(name);
    while (hasComponentConflict(name, schema)) {
      name = base + suffix++;
      schema = definition.apply(name);
    }
    additions.addSchemas(name, schema);
    return name;
  }

  private static Schema<Object> ref(String name) {
    Schema<Object> ref = new Schema<>();
    ref.set$ref(SCHEMA_REF + name);
    return ref;
  }

  // Core flattens additional members and envelope values when writing ErrorObject.
  private Schema<?> errorDocument() {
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

  private Schema<?> links() {
    if (linkObjectName == null) {
      linkObjectName = sharedComponent("JsonApi.LinkObject", WireSchemas::linkObject);
    }
    var value = nonNullLink(linkObjectName);
    value.addOneOfItem(typedSchema("null"));
    var links = typedSchema(OBJECT_TYPE);
    links.addPatternProperty("^@", new Schema<>());
    links.setAdditionalProperties(value);
    return links;
  }

  private static Schema<Object> nonNullLink(String objectName) {
    var link = new Schema<>();
    link.addOneOfItem(uriReference());
    link.addOneOfItem(ref(objectName));
    return link;
  }

  private static Schema<?> linkObject(String name) {
    var object = typedSchema(OBJECT_TYPE);
    object.addProperty("href", uriReference()).addRequiredItem("href");
    object.addProperty("rel", typedSchema(STRING_TYPE));
    object.addProperty("describedby", nonNullLink(name));
    object.addProperty("title", typedSchema(STRING_TYPE));
    object.addProperty("type", typedSchema(STRING_TYPE));
    object.addProperty("hreflang", array(typedSchema(STRING_TYPE)));
    object.addProperty("meta", typedSchema(OBJECT_TYPE));
    return object;
  }

  private static Schema<?> uriReference() {
    return typedSchema(STRING_TYPE).format("uri-reference");
  }

  Schema<Object> linkage(Type type) {
    boolean many = LinkageBody.isIdentifierList(type);
    boolean nullable = type == JsonApiToOneRelationship.class;
    if (!many && !nullable && type != ResourceIdentifier.class) {
      throw new UnsupportedOperationException("Unsupported relationship response");
    }
    var id = identifier(typedSchema(STRING_TYPE), typedSchema(STRING_TYPE), nullable);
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

  private static Schema<Object> identifier(Schema<?> type, Schema<?> value, boolean nullable) {
    var id = typedSchema(OBJECT_TYPE);
    if (nullable) {
      id.addType("null");
    }
    id.addProperty("type", type).addRequiredItem("type");
    id.addProperty("id", value).addRequiredItem("id");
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
