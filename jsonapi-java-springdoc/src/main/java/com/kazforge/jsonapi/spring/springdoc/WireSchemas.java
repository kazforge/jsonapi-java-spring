package com.kazforge.jsonapi.spring.springdoc;

import static com.kazforge.jsonapi.core.model.JsonApiMembers.ERRORS;
import static com.kazforge.jsonapi.core.model.JsonApiMembers.LINKS;
import static com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use.*;

import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.jackson3.Jackson3JsonApi;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription;
import com.kazforge.jsonapi.jackson3.mapping.ResourceDescription.Use;
import com.kazforge.jsonapi.representation.RepresentationPolicy;
import com.kazforge.jsonapi.spring.webmvc.document.*;
import com.kazforge.jsonapi.spring.webmvc.internal.LinkageBody;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.metadata.BeanDescriptor;
import java.lang.reflect.Type;
import java.util.*;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeanUtils;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.web.bind.annotation.BindParam;

/** A per-operation projection. All nodes we modify are owned by this operation. */
@NullMarked
final class WireSchemas {
  private static final String OBJECT_TYPE = "object";
  private static final String STRING_TYPE = "string";

  final Set<String> notes = new LinkedHashSet<>();
  private final JsonApi runtime;
  private final RepresentationPolicy policy;
  private final Validator validator;
  private final Components components;

  WireSchemas(
      JsonApi runtime, RepresentationPolicy policy, Validator validator, Components components) {
    this.runtime = runtime;
    this.policy = policy;
    this.validator = validator;
    this.components = components;
  }

  ResourceDescription resolve(ResolvableType type, Use use) {
    Class<?> model = type.toClass();
    if (type.hasGenerics()) throw new UnsupportedOperationException("Use concrete DTO classes");
    if (!(runtime instanceof Jackson3JsonApi jackson))
      throw new UnsupportedOperationException("Requires Jackson 3 mapping descriptions");
    return jackson
        .describe(model, use)
        .orElseThrow(() ->
            new UnsupportedOperationException(
                "No resolved " + use + " mapping for " + model.getSimpleName()));
  }

  void query(List<Parameter> parameters, MethodParameter input) {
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
      if (key == null) continue;
      completeQueryParameter(queryParameter(parameters, key.value()), binding, bean);
    }
  }

  private void completeQueryParameter(
      Parameter parameter, MethodParameter binding, @Nullable BeanDescriptor bean) {
    if (parameter.getSchema() != null || parameter.getContent() != null) return;
    var property =
        bean == null ? null : bean.getConstraintsForProperty(binding.getParameter().getName());
    var value = Scalars.query(binding, property, components, notes);
    parameter.setSchema(value.schema());
    if (value.required() && parameter.getRequired() == null) parameter.setRequired(true);
    if (binding.getParameterType() == List.class && parameter.getStyle() == null)
      parameter.style(Parameter.StyleEnum.FORM).explode(true);
  }

  private static Parameter queryParameter(List<Parameter> parameters, String name) {
    for (var parameter : parameters) {
      if ("query".equals(parameter.getIn()) && name.equals(parameter.getName())) return parameter;
    }
    var added = new QueryParameter().name(name);
    parameters.add(added);
    return added;
  }

  Schema<Object> request(ResourceDescription description, MethodParameter input, boolean allowId) {
    return document(resource(description, input.getParameterType(), input, allowId));
  }

  Schema<Object> response(ResolvableType type) {
    boolean nullable = type.resolve() == JsonApiNullableResponse.class;
    boolean envelope = nullable || type.resolve() == JsonApiResponse.class;
    if (envelope) type = type.getGeneric(0);
    boolean many = type.as(Iterable.class) != ResolvableType.NONE;
    if (many) type = type.as(Iterable.class).getGeneric(0);
    var description = resolve(type, RESOURCE_WRITE);
    var item = resource(description, type.toClass(), null, true);
    if (nullable) item.addType("null");
    var document = document(many ? array(item) : item);
    if (envelope) {
      document.addProperty(LINKS, links());
      document.addProperty("meta", typedSchema(OBJECT_TYPE));
      notes.add("Envelope members are optional. Link names and metadata are application-defined.");
    }
    var included = includedResources(description);
    if (!included.isEmpty()) {
      var choices = new Schema<>();
      included.forEach(choices::addOneOfItem);
      var resources = array(included.size() == 1 ? included.getFirst() : choices);
      resources.setMaxItems(policy.maxIncludedResources());
      document.addProperty("included", resources);
    }
    return document;
  }

  private List<Schema<Object>> includedResources(ResourceDescription root) {
    // Visit each type at its shallowest allowed depth, including cycles back to the root.
    var included = new LinkedHashMap<String, Schema<Object>>();
    List<ResourceDescription> level = List.of(root);
    for (int depth = 0; depth < policy.maxIncludeDepth() && !level.isEmpty(); depth++) {
      var next = new ArrayList<ResourceDescription>();
      for (var source : level) {
        for (var link : source.relationships()) {
          if (included.containsKey(link.targetType())
              || !policy.includePolicy().allows(source.resourceType(), link.name())) continue;
          var target = Objects.requireNonNull(link.writeTarget());
          var related = resolve(ResolvableType.forClass(target), RESOURCE_WRITE);
          included.put(link.targetType(), resource(related, target, null, true));
          next.add(related);
        }
      }
      level = next;
    }
    return List.copyOf(included.values());
  }

  private Schema<Object> resource(
      ResourceDescription description,
      Class<?> model,
      @Nullable MethodParameter input,
      boolean allowId) {
    boolean patch = description.use() == TYPED_PATCH;
    boolean create = description.use() == CREATE_READ;
    var result = typedSchema(OBJECT_TYPE);
    result.addProperty("type", literal(description.resourceType())).addRequiredItem("type");
    // Client ID policy applies even when the DTO has no mapped identity.
    if (!create || allowId) result.addProperty("id", typedSchema(STRING_TYPE));
    else result.setNot(new Schema<>().required(List.of("id")));
    if (!create) result.addRequiredItem("id");
    var attributes = projectAttributes(description, model, input);
    if (attributes.getRequired() != null) result.addRequiredItem("attributes");
    var relationships = projectRelationships(description, patch);
    if (patch) {
      result.setNot(new Schema<>().required(List.of("meta")));
      attributes.setAdditionalProperties(false);
      relationships.setAdditionalProperties(false);
    }
    if (!description.attributes().isEmpty() || patch) result.addProperty("attributes", attributes);
    if (!description.relationships().isEmpty() || patch)
      result.addProperty("relationships", relationships);
    return result;
  }

  private Schema<Object> projectAttributes(
      ResourceDescription description, Class<?> model, @Nullable MethodParameter input) {
    var attributes = typedSchema(OBJECT_TYPE);
    var properties = new Scalars(model, input, validator, components, notes);
    for (var attribute : description.attributes()) {
      var scalar = properties.project(attribute);
      attributes.addProperty(attribute.name(), scalar.schema());
      if (scalar.required()) attributes.addRequiredItem(attribute.name());
    }
    return attributes;
  }

  private static Schema<Object> projectRelationships(
      ResourceDescription description, boolean patch) {
    var relationships = typedSchema(OBJECT_TYPE);
    for (var relationship : description.relationships()) {
      var id = identifier(literal(relationship.targetType()), !relationship.toMany());
      id.setAdditionalProperties(false);
      var rel = dataObject(relationship.toMany() ? array(id) : id);
      if (patch) rel.setNot(new Schema<>().required(List.of("meta")));
      relationships.addProperty(relationship.name(), rel);
    }
    return relationships;
  }

  Schema<Object> errors() {
    var generated = errorDocument();
    var mapper = Json31.mapper();
    var shared = components.getSchemas();
    String name = "JsonApi.ErrorDocument";
    for (int suffix = 2; ; suffix++) {
      var existing = shared == null ? null : shared.get(name);
      if (existing == null) {
        components.addSchemas(name, generated);
        return ref(name);
      }
      if (mapper.valueToTree(existing).equals(mapper.valueToTree(generated))) return ref(name);
      name = "JsonApi.ErrorDocument" + suffix;
    }
  }

  private static Schema<Object> ref(String name) {
    Schema<Object> ref = new Schema<>();
    ref.set$ref("#/components/schemas/" + name);
    return ref;
  }

  // Core flattens additional members and envelope values when writing ErrorObject.
  private static Schema<?> errorDocument() {
    var source = typedSchema(OBJECT_TYPE);
    for (String key : List.of("pointer", "parameter", "header"))
      source.addProperty(key, typedSchema(STRING_TYPE));
    var error = typedSchema(OBJECT_TYPE);
    for (String key : List.of("id", "status", "code", "title", "detail"))
      error.addProperty(key, typedSchema(STRING_TYPE));
    error.addProperty("source", source);
    error.addProperty(LINKS, links());
    error.addProperty("meta", typedSchema(OBJECT_TYPE));
    for (String key : error.getProperties().keySet())
      error.addAnyOfItem(new Schema<>().required(List.of(key)));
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

  static Schema<Object> linkage(Type type) {
    boolean many = LinkageBody.isIdentifierList(type);
    boolean nullable = type == JsonApiToOneRelationship.class;
    if (!many && !nullable && type != ResourceIdentifier.class)
      throw new UnsupportedOperationException("Unsupported relationship response");
    var id = identifier(typedSchema(STRING_TYPE), nullable);
    id.addPatternProperty("^@", new Schema<>());
    id.setAdditionalProperties(false);
    id.addProperty("lid", typedSchema(STRING_TYPE));
    id.addProperty("meta", typedSchema(OBJECT_TYPE));
    return document(many ? array(id) : id);
  }

  private static Schema<Object> identifier(Schema<?> type, boolean nullable) {
    var id = typedSchema(OBJECT_TYPE);
    if (nullable) id.addType("null");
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
