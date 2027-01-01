package com.kazforge.jsonapi.spring.springdoc;

import static org.junit.jupiter.api.Assertions.*;

import com.kazforge.jsonapi.api.JsonApi;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.PathParameter;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    classes = {SpringdocTestApplication.class, SpringdocHttpTest.PathOverrides.class},
    properties = "logging.level.com.kazforge.jsonapi.spring.springdoc=DEBUG",
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SpringdocHttpTest {
  @LocalServerPort int port;

  @Autowired JsonMapper mapper;
  private final HttpClient client = HttpClient.newHttpClient();
  JsonNode spec;
  private final SchemaRegistry schemas = SchemaRegistry.withDialect(Dialects.getDraft202012());

  @BeforeAll
  void read() throws Exception {
    spec = exchange("GET", "/v3/api-docs", null, 200);
    validateOpenApi(spec);
  }

  private void validateOpenApi(JsonNode document) throws IOException {
    try (var source = getClass().getResourceAsStream("/openapi/3.1/schema/2025-09-15")) {
      assertNotNull(source);
      assertEquals(List.of(), schemas.getSchema(source).validate(document));
    }
    // The OpenAPI document schema deliberately leaves Schema Objects to their own dialect.
    var meta = schemas.getSchema(SchemaLocation.of("https://json-schema.org/draft/2020-12/schema"));
    for (var schema : document.findValues("schema")) {
      assertEquals(List.of(), meta.validate(schema));
    }
    for (var schema : document.at("/components/schemas")) {
      assertEquals(List.of(), meta.validate(schema));
    }
    for (var ref : document.findValues("$ref")) {
      var target = ref.asString();
      assertTrue(
          target.startsWith("#/") && !document.at(target.substring(1)).isMissingNode(), target);
    }
  }

  private void checkPayload(String path, JsonNode body, boolean valid) {
    var target = jsonApi(spec.at(path)).path("schema");
    assertTrue(target.isObject(), path);
    var schema = mapper.createObjectNode();
    schema.putArray("allOf").add(target);
    schema.set("components", spec.path("components"));
    var errors = schemas.getSchema(schema).validate(body);
    assertEquals(valid, errors.isEmpty(), () -> path + " " + errors);
  }

  @Test
  void runsWithTheSelectedBootAndSpringdocVersions() {
    assertEquals(System.getProperty("boot.expectedVersion"), SpringBootVersion.getVersion());
    assertEquals(
        System.getProperty("springdoc.expectedVersion"),
        OpenApiWebMvcResource.class.getPackage().getImplementationVersion());
  }

  @Test
  void diagnosticsStayInTheLog(CapturedOutput output) {
    assertTrue(spec.findValues("x-jsonapi-unsupported").isEmpty());
    assertTrue(spec.findValues("x-jsonapi-notes").isEmpty());
    var log = output.getAll();
    assertTrue(
        log.lines()
            .anyMatch(line -> line.contains("WARN") && line.contains("Controller#unsupported")));
    assertFalse(log.contains("Controller#custom"));
    assertTrue(log.contains("Unsupported relationship response"));
    assertTrue(
        log.lines()
            .anyMatch(line -> line.contains("DEBUG") && line.contains("property codec or format")));
    assertTrue(log.contains("verify Email"));
    assertTrue(log.contains("labels: use @Schema to document this Java pattern"));
  }

  JsonNode exchange(String method, String path, @Nullable String body, int expected)
      throws Exception {
    String media =
        path.startsWith("/ordinary") || path.startsWith("/v3")
            ? "application/json"
            : JsonApi.MEDIA_TYPE;
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(30))
            .header("Accept", expected == 406 ? "text/plain" : media);
    if (body != null) {
      request.header("Content-Type", expected == 415 ? "application/json" : media);
    }
    request.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
    var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(expected, response.statusCode(), response.body());
    if (expected == 204) {
      assertTrue(response.body().isEmpty());
      return mapper.nullNode();
    }
    assertTrue(response.headers().firstValue("content-type").orElseThrow().startsWith(media));
    if ("HEAD".equals(method)) {
      assertTrue(response.body().isEmpty());
      return mapper.missingNode();
    }
    return mapper.readTree(response.body());
  }

  private static JsonNode jsonApi(JsonNode message) {
    return message.path("content").path(JsonApi.MEDIA_TYPE);
  }

  private static void assertReference(String component, JsonNode message) {
    assertEquals(
        "#/components/schemas/" + component,
        jsonApi(message).at("/schema/$ref").asString(),
        message::toString);
  }

  private void assertPlainString(JsonNode schema) {
    assertEquals(mapper.createObjectNode().put("type", "string"), schema);
  }

  private JsonNode payload(String path) {
    return data(spec, spec.at(path));
  }

  private static JsonNode resolve(JsonNode document, JsonNode schema) {
    var reference = schema.path("$ref");
    return reference.isString() ? document.at(reference.asString().substring(1)) : schema;
  }

  private static JsonNode data(JsonNode document, JsonNode message) {
    return resolve(
        document, resolve(document, jsonApi(message).path("schema")).at("/properties/data"));
  }

  @Test
  void namedGroupUsesTheSameConfiguredRuntime() throws Exception {
    var group = exchange("GET", "/v3/api-docs/publishing", null, 200);
    validateOpenApi(group);
    var content = "/paths/~1articles/get/responses/200/content";
    assertEquals(spec.at(content), group.at(content));
    var list = data(group, group.at("/paths/~1articles/get/responses/200"));
    assertEquals(
        "people",
        resolve(group, list.path("items"))
            .at(
                "/properties/relationships/properties/author/properties/data/properties/type/enum/0")
            .asString());
    assertEquals(
        spec.at("/paths/~1articles~1{id}/patch/requestBody"),
        group.at("/paths/~1articles~1{id}/patch/requestBody"));
    assertEquals(
        spec.at("/paths/~1articles~1{id}/patch/parameters"),
        group.at("/paths/~1articles~1{id}/patch/parameters"));
    assertFalse(group.at("/paths/~1ordinary").isMissingNode());
    assertTrue(group.at("/paths/~1notes").isMissingNode());
  }

  @Test
  void reusesWireModelsWithoutMergingDifferentRequestContracts() {
    var output = jsonApi(spec.at("/paths/~1articles/post/responses/201")).path("schema");
    assertEquals(
        "#/components/schemas/JsonApi.Article.ResponseDocument", output.path("$ref").asString());
    assertEquals(
        output, jsonApi(spec.at("/paths/~1articles~1{id}/patch/responses/200")).path("schema"));
    var single = resolve(spec, output).at("/properties/data/$ref");
    var collection = jsonApi(spec.at("/paths/~1articles/get/responses/200")).path("schema");
    assertEquals("#/components/schemas/JsonApi.Article.ResponseResource", single.asString());
    assertEquals(single, resolve(spec, collection).at("/properties/data/items/$ref"));

    // All three endpoints accept NewArticle, but each enforces a different request contract.
    var creates =
        List.of("articles", "manual", "mixed").stream()
            .map(path ->
                jsonApi(spec.at("/paths/~1" + path + "/post/requestBody")).at("/schema/$ref"))
            .toList();
    assertTrue(creates.stream().allMatch(JsonNode::isString));
    assertEquals(3L, creates.stream().distinct().count());
  }

  @Test
  void listItemsUseTheEndpointValidationGroup() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"scores":[0]}}}
        """;
    checkContactRequest(body, 200, 400);
    checkContactRequest(body.replace("[0]", "[11]"), 400, 200);
    var items =
        payload("/paths/~1contacts/post/requestBody")
            .at("/properties/attributes/properties/scores/items");
    assertEquals("Contact score", items.path("description").asString());
  }

  @Test
  void cascadesIntoContactLists() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"recipients":[%s],"batches":[[%s]]}}}
        """;
    var valid = "{\"phone\":\"123\",\"email\":\"a\"}";
    checkContactRequest(body.formatted(valid, valid), 200, 200);
    checkContactRequest(body.formatted("{}", valid), 400, 400);
    checkContactRequest(body.formatted(valid, "{}"), 400, 400);
    checkContactRequest(body.formatted(valid, "{\"email\":\"a\"}"), 400, 200);
  }

  @Test
  void contactArraysCascadeAndConvertGroups() throws Exception {
    checkBookContacts("phone", "email", 200);
    checkBookContacts("email", "email", 400);
    checkBookContacts("phone", "phone", 400);
  }

  private void checkBookContacts(String authorField, String editorField, int status)
      throws Exception {
    var body =
        """
        {"data":{"type":"books","id":"1","attributes":{"display-title":"News",
          "authors":[{"%s":"123"}],"editors":[{"%s":"a"}]}}}
        """
            .formatted(authorField, editorField);
    exchange("POST", "/books", body, status);
    checkPayload("/paths/~1books/post/requestBody", mapper.readTree(body), status == 200);
  }

  @Test
  void convertsGroupsForMapValuesInContactLists() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"contacts":{
          "scheduled":[{"2025-01-01":{"%s":"a"}}],"uncheckedBatches":[[{}]]}}}}
        """;
    checkContactRequest(body.formatted("phone"), 400, 400);
    checkContactRequest(body.formatted("email"), 200, 200);
  }

  @Test
  void nestedListsUseTheEndpointGroupForRowsAndCells() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"contacts":{"matrix":%s}}}}
        """;
    checkContactRequest(body.formatted("[[]]"), 200, 400);
    checkContactRequest(body.formatted("[[0]]"), 400, 200);
    checkContactRequest(body.formatted("[[1]]"), 200, 200);
  }

  @Test
  void patchValidatesSuppliedListItems() throws Exception {
    var path = "/paths/~1deliveries~1{id}/patch/requestBody";
    var body =
        """
        {"data":{"type":"deliveries","id":"1","attributes":%s}}
        """;
    for (var attributes :
        List.of(
            "{}",
            "{\"matrix\":null}",
            "{\"matrix\":[[1]]}",
            "{\"labels\":[\"ABC\"]}",
            "{\"scores\":null,\"ratings\":null}",
            "{\"scores\":[1],\"ratings\":[1]}")) {
      var request = body.formatted(attributes);
      exchange("PATCH", "/deliveries/1", request, 200);
      checkPayload(path, mapper.readTree(request), true);
    }
    var invalid = body.formatted("{\"scores\":[0]}");
    var error = exchange("PATCH", "/deliveries/1", invalid, 400);
    assertEquals("/data/attributes/scores/0", error.at("/errors/0/source/pointer").asString());
    checkPayload(path, mapper.readTree(invalid), false);

    var invalidMatrix = body.formatted("{\"matrix\":[[0]]}");
    var matrixError = exchange("PATCH", "/deliveries/1", invalidMatrix, 400);
    assertEquals(
        "/data/attributes/matrix/0/0", matrixError.at("/errors/0/source/pointer").asString());
    checkPayload(path, mapper.readTree(invalidMatrix), false);

    // Explicit item and property schemas both take precedence over @Positive.
    for (var field : List.of("ratings", "ranks")) {
      var overridden = body.formatted("{\"" + field + "\":[0]}");
      exchange("PATCH", "/deliveries/1", overridden, 400);
      checkPayload(path, mapper.readTree(overridden), true);
    }
  }

  @Test
  void nestedPatchPresenceUsesTheSuppliedValueSchema() throws Exception {
    var path = "/paths/~1deliveries~1{id}/patch/requestBody";
    var body =
        """
        {"data":{"type":"deliveries","id":"1","attributes":{"address":%s}}}
        """;
    var changes =
        Map.of(
            "{}",
            "Old",
            "{\"details\":42}",
            "Old",
            "{\"weights\":[10]}",
            "Old",
            "{\"street\":null}",
            "cleared",
            "{\"street\":\"Baker\"}",
            "Baker");
    for (var change : changes.entrySet()) {
      var request = body.formatted(change.getKey());
      var response = exchange("PATCH", "/deliveries/1", request, 200);
      assertEquals(
          change.getValue(), response.at("/data/attributes/destination/street").asString());
      checkPayload(path, mapper.readTree(request), true);
    }
    for (var change :
        List.of(
            "{\"street\":\"Longer\"}",
            "{\"post-code\":null}",
            "{\"details\":null}",
            "{\"weights\":[9]}")) {
      var request = body.formatted(change);
      exchange("PATCH", "/deliveries/1", request, 400);
      checkPayload(path, mapper.readTree(request), false);
    }
    checkPayload(
        path, mapper.readTree(body.formatted("{\"street\":{\"value\":\"Baker\"}}")), false);
    var address = resolve(spec, payload(path).at("/properties/attributes/properties/address"));
    assertEquals(10, address.at("/properties/label/maxLength").asInt());
    var overridden = body.formatted("{\"label\":\"\"}");
    exchange("PATCH", "/deliveries/1", overridden, 400);
    checkPayload(path, mapper.readTree(overridden), true);
  }

  @Test
  void patchUsesTheTightestItemBounds() throws Exception {
    for (var weights : List.of("[10,20]", "[9]", "[21]")) {
      var request =
          """
          {"data":{"type":"deliveries","id":"1","attributes":{"weights":%s}}}
          """
              .formatted(weights);
      boolean valid = weights.equals("[10,20]");
      exchange("PATCH", "/deliveries/1", request, valid ? 200 : 400);
      checkPayload("/paths/~1deliveries~1{id}/patch/requestBody", mapper.readTree(request), valid);
    }
  }

  @Test
  void writeOnlyListItemsUseDeserializationMetadata() throws Exception {
    var path = "/paths/~1deliveries/post/requestBody";
    var body =
        """
        {"data":{"type":"deliveries","id":"1","attributes":{"destination":{"post-code":1,%s}}}}
        """;
    for (var field :
        List.of(
            "\"matrix\":[[1]]",
            "\"codes\":[1]",
            "\"initials\":[\"😀\"]",
            "\"aliases\":[\"ABC\"]")) {
      var request = body.formatted(field);
      exchange("POST", "/deliveries", request, 200);
      checkPayload(path, mapper.readTree(request), true);
    }
    for (var field : List.of("\"codes\":[0]", "\"initials\":[\"\"]", "\"initials\":[\"abc\"]")) {
      var request = body.formatted(field);
      exchange("POST", "/deliveries", request, 400);
      checkPayload(path, mapper.readTree(request), false);
    }
    var invalidMatrix = body.formatted("\"matrix\":[[0]]");
    var error = exchange("POST", "/deliveries", invalidMatrix, 400);
    assertEquals(
        "/data/attributes/destination/matrix/0/0", error.at("/errors/0/source/pointer").asString());
    checkPayload(path, mapper.readTree(invalidMatrix), false);

    var overridden = body.formatted("\"ratings\":[0]");
    exchange("POST", "/deliveries", overridden, 400);
    checkPayload(path, mapper.readTree(overridden), true);
  }

  @Test
  void listItemLengthAccountsForUtf16() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"labels":["😀"]}}}
        """;
    checkContactRequest(body, 200, 200);
    checkContactRequest(body.replace("😀", ""), 400, 200);
    checkContactRequest(body.replace("😀", "abc"), 400, 200);
  }

  @Test
  void nestedConstraintsUseTheEndpointValidationGroup() throws Exception {
    checkContact("contact", "phone", 200, 400);
    checkContact("contact", "email", 400, 200);
    checkContact("backup", "phone", 400, 400);
    checkContact("backup", "email", 200, 200);
  }

  private void checkContact(String property, String field, int create, int draft) throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"%s":{"%s":"123"}}}}
        """
            .formatted(property, field);
    checkContactRequest(body, create, draft);
  }

  private void checkContactRequest(String body, int create, int draft) throws Exception {
    exchange("POST", "/contacts", body, create);
    exchange("POST", "/contacts/draft", body, draft);
    checkPayload("/paths/~1contacts/post/requestBody", mapper.readTree(body), create == 200);
    checkPayload("/paths/~1contacts~1draft/post/requestBody", mapper.readTree(body), draft == 200);
  }

  @Test
  void cascadesAndConvertsInheritedGroupsAtEachProperty() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"backup":{"email":"a"},
        "contacts":{"unchecked":{},"checked":{"phone":"123"},"converted":{"email":"b"}}}}}
        """;
    checkPublish(body, 200);
    checkPublish(body.replace("\"email\":\"a\"", "\"phone\":\"123\""), 400);
    checkPublish(body.replace("\"email\":\"b\"", "\"phone\":\"123\""), 400);
    checkPublish(body.replace("phone", "email"), 400);
  }

  private void checkPublish(String body, int status) throws Exception {
    exchange("POST", "/contacts/publish", body, status);
    checkPayload(
        "/paths/~1contacts~1publish/post/requestBody", mapper.readTree(body), status == 200);
  }

  @Test
  void mapValuesInheritConstraintsFromTheirConvertedGroup() throws Exception {
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"archive":{"2025-01-01":{}},
        "calendar":{"2025-01-01":{"phone":"123"}}}}}
        """;
    exchange("POST", "/contacts", body, 200);
    checkPayload("/paths/~1contacts/post/requestBody", mapper.readTree(body), true);
    var invalid = body.replace("phone", "email");
    exchange("POST", "/contacts", invalid, 400);
    checkPayload("/paths/~1contacts/post/requestBody", mapper.readTree(invalid), false);
  }

  @Test
  void nestedAndRecursiveReferencesUseTheSameResponseVariant() throws Exception {
    var path = "/paths/~1trees/get/responses/200";
    var document = exchange("GET", "/trees", null, 200);
    assertEquals(0, document.at("/data/attributes/tree/root/children/0/score").asInt(-1));
    checkPayload(path, document, true);
    var attributes = payload(path).at("/properties/attributes/properties");
    assertTrue(attributes.at("/heights/readOnly").asBoolean());
    var root = attributes.get("root");
    assertEquals("#/components/schemas/JsonApi.TreeNode.Unvalidated", root.path("$ref").asString());
    assertEquals(root, resolve(spec, attributes.get("tree")).at("/properties/root"));
    assertEquals(root, resolve(spec, root).at("/properties/children/items"));
  }

  @Test
  void nonCascadedAddressesDoNotEnforceTheDestinationMinimum() throws Exception {
    var body =
        """
        {"data":{"type":"deliveries","id":"1","attributes":{"destination":{"post-code":7},
         "stops":[{"post-code":0}],"alternatives":{"home":{"post-code":0}}}}}
        """;
    var created = exchange("POST", "/deliveries", body, 200);
    checkPayload("/paths/~1deliveries/post/responses/200", created, true);
    checkPayload("/paths/~1deliveries/post/requestBody", mapper.readTree(body), true);
  }

  @Test
  void reusesNestedSchemasForEquivalentValidation() throws Exception {
    var single = "/paths/~1deliveries~1{id}/get/responses/200";
    var post = "/paths/~1deliveries/post";
    var patch = "/paths/~1deliveries~1{id}/patch";
    var attrs = payload(single).at("/properties/attributes/properties");
    var address = attrs.at("/destination/$ref");
    assertTrue(address.isString(), attrs.toString());
    assertEquals(address, attrs.at("/stops/items/$ref"));
    assertEquals(address, attrs.at("/alternatives/additionalProperties/$ref"));
    var createAttrs = payload(post + "/requestBody").at("/properties/attributes/properties");
    assertEquals(address, createAttrs.at("/stops/items/$ref"));
    assertNotEquals(address, createAttrs.at("/destination/$ref"));
    assertEquals(2, createAttrs.at("/alternatives/maxProperties").asInt());
    assertEquals(address, createAttrs.at("/alternatives/additionalProperties/$ref"));
    var addressSchema = resolve(spec, createAttrs.get("destination"));
    assertEquals(1, addressSchema.at("/properties/post-code/minimum").asInt());
    var region = addressSchema.at("/properties/region/$ref");
    assertTrue(region.isString());
    assertEquals(region, resolve(spec, attrs.get("destination")).at("/properties/region/$ref"));
    assertTrue(addressSchema.at("/properties/instructions/writeOnly").asBoolean());
    var document = exchange("GET", "/deliveries/1", null, 200);
    checkPayload(single, document, true);
    checkPayload(post + "/requestBody", document, true);
    var invalid = document.toString().replace("\"post-code\":7", "\"post-code\":0");
    checkPayload(post + "/requestBody", mapper.readTree(invalid), false);
    exchange("POST", "/deliveries", invalid, 400);
    var withInstructions =
        document
            .toString()
            .replace("\"post-code\":7", "\"post-code\":7,\"instructions\":\"Ring bell\"");
    var created = exchange("POST", "/deliveries", withInstructions, 200);
    assertTrue(created.findValues("instructions").isEmpty());
    checkPayload(post + "/responses/200", created, true);
    var changes =
        """
        {"data":{"type":"deliveries","id":"1","attributes":{"stops":[{"post-code":9,"region":{"code":"DE"}}]}}}
        """;
    checkPayload(patch + "/requestBody", mapper.readTree(changes), true);
    assertTrue(
        payload(patch + "/requestBody")
            .at("/properties/attributes/properties/stops")
            .findValues("$ref")
            .contains(address));
    var edited = exchange("PATCH", "/deliveries/1", changes, 200);
    checkPayload(patch + "/responses/200", edited, true);
    assertEquals(9, edited.at("/data/attributes/stops/0/post-code").asInt());
  }

  @Test
  void qualifiesBothCollidingClassesEvenWhenOnlyOneIsInTheGroup() throws Exception {
    var editorialPath = "/paths/~1articles~1editorial-card/get/responses/200";
    var directoryPath = "/paths/~1directory-card/get/responses/200";
    var prefix = "JsonApi." + SpringdocTestApplication.class.getName() + ".";
    var editorial = prefix + "Editorial.Card.ResponseDocument";
    assertReference(editorial, spec.at(editorialPath));
    assertReference(prefix + "Directory.Card.ResponseDocument", spec.at(directoryPath));
    assertTrue(payload(editorialPath).at("/properties/attributes/properties/headline").isObject());
    assertTrue(payload(directoryPath).at("/properties/attributes/properties/phone").isObject());

    var directoryId = payload(directoryPath).at("/properties/id");
    assertEquals("string", directoryId.path("type").asString());
    assertEquals("Directory key", directoryId.path("description").asString());
    assertFalse(directoryId.has("format"));
    var card = exchange("GET", "/directory-card", null, 200);
    assertEquals("unlisted", card.at("/data/id").asString());
    assertEquals(card.at("/data/id"), directoryId.path("example"));
    assertPlainString(payload(editorialPath).at("/properties/id"));

    var publishing = exchange("GET", "/v3/api-docs/publishing", null, 200);
    assertTrue(publishing.at(directoryPath).isMissingNode());
    assertReference(editorial, publishing.at(editorialPath));
  }

  @Test
  void create() throws Exception {
    var input = payload("/paths/~1articles/post/requestBody");
    assertFalse(input.path("properties").has("id"));
    assertEquals("id", input.at("/not/required/0").asString());
    assertEquals("title", input.at("/properties/attributes/required/0").asString());
    assertEquals(200, input.at("/properties/attributes/properties/title/maxLength").asInt());
    var code = input.at("/properties/attributes/properties/code");
    assertEquals(
        List.of("^(?:[A-Z]+)$"),
        code.findValues("pattern").stream().map(JsonNode::asString).toList());
    assertEquals(7, input.at("/properties/attributes/properties/rating/maximum").asInt());
    assertTrue(payload("/paths/~1articles/post/responses/201").isObject());
    for (String attrs :
        List.of(
            "{}",
            "{\"title\":\"  \"}",
            "{\"title\":\"A\",\"rating\":8}",
            "{\"title\":\"A\",\"code\":\"aa\"}")) {
      exchange(
          "POST",
          "/articles",
          "{\"data\":{\"type\":\"articles\",\"attributes\":" + attrs + "}}",
          400);
    }
    exchange(
        "POST",
        "/articles",
        "{\"data\":{\"type\":\"articles\",\"attributes\":{\"title\":\"Hello\",\"rating\":3,\"code\":\"ABC\"}}}",
        201);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class PathOverrides {
    @Bean
    OpenAPI deliveryParameters() {
      var region = new PathParameter().name("region").schema(new IntegerSchema());
      var alias = new Parameter().$ref("RegionId");
      var reference = new Parameter().$ref("RegionAlias");
      return new OpenAPI()
          .components(
              new Components()
                  .addParameters("RegionId", region)
                  .addParameters("RegionAlias", alias))
          .path(
              "/regions/{region}/shops/{shop}/deliveries/{id}",
              new PathItem().addParametersItem(reference));
    }
  }

  private static List<JsonNode> pathParameters(JsonNode operation) {
    return operation
        .path("parameters")
        .valueStream()
        .filter(parameter -> "path".equals(parameter.path("in").asString()))
        .toList();
  }

  @Test
  void pathParameters() throws Exception {
    for (var resource : List.of("articles", "books", "titles", "authors")) {
      var parameters = pathParameters(spec.at("/paths/~1" + resource + "~1{id}/patch"));
      assertEquals(1, parameters.size(), resource);
      assertPathParameter(parameters.get(0), "id");
    }

    var delivery = pathParameters(spec.at("/paths/~1deliveries~1{id}/get"));
    assertEquals(1, delivery.size());
    assertPathParameter(delivery.get(0), "id");
    assertEquals("Delivery number", delivery.getFirst().path("description").asString());
    var route = spec.at("/paths/~1regions~1{region}~1shops~1{shop}~1deliveries~1{id}");
    var alias = resolve(spec, route.at("/parameters/0"));
    var region = resolve(spec, alias);
    assertEquals("region", region.path("name").asString());
    assertEquals("integer", region.at("/schema/type").asString());
    var nested = pathParameters(route.path("get"));
    assertEquals(2, nested.size());
    assertEquals(delivery.get(0), nested.get(0));
    assertPathParameter(nested.get(1), "shop");
    var response = exchange("GET", "/regions/42/shops/west/deliveries/7", null, 200);
    assertEquals("7", response.at("/data/id").asString());
  }

  private void assertPathParameter(JsonNode parameter, String name) {
    assertEquals(name, parameter.path("name").asString());
    assertEquals("path", parameter.path("in").asString());
    assertTrue(parameter.path("required").asBoolean());
    assertPlainString(parameter.path("schema"));
  }

  @Test
  void escapedBraceOutsideGroupDoesNotBreakProjection() throws Exception {
    var response = exchange("GET", "/special/%7D", null, 200);
    assertEquals("Special", response.at("/data/attributes/title").asString());
    var group = exchange("GET", "/v3/api-docs/publishing", null, 200);
    assertPathParameter(pathParameters(group.at("/paths/~1articles~1{id}/patch")).getFirst(), "id");
  }

  @Test
  void patch() throws Exception {
    var patch = spec.at("/paths/~1articles~1{id}/patch");
    assertEquals("Edit an article", patch.path("description").asString());
    assertEquals("Identity conflict", patch.at("/responses/409/description").asString());
    var conflict = jsonApi(patch.at("/responses/409"));
    assertFalse(conflict.has("example"));
    assertEquals(
        "Article ID mismatch", conflict.at("/examples/conflict/value/errors/0/title").asString());
    var edit = jsonApi(patch.path("requestBody")).at("/examples/edit/value");
    assertEquals("42", edit.at("/data/id").asString());
    checkPayload("/paths/~1articles~1{id}/patch/requestBody", edit, true);
    exchange("PATCH", "/articles/42", edit.toString(), 200);
    assertTrue(payload("/paths/~1articles~1{id}/patch/responses/200").isObject());
    var input = payload("/paths/~1articles~1{id}/patch/requestBody");
    var attrs = input.at("/properties/attributes");
    assertFalse(attrs.has("required"));
    assertEquals(200, attrs.at("/properties/title/maxLength").asInt());
    assertEquals(12, attrs.at("/properties/body/maxLength").asInt());
    assertEquals("Short title", attrs.at("/properties/title/description").asString());
    assertEquals("Text or null to clear", attrs.at("/properties/body/description").asString());
    assertTrue(attrs.at("/properties/body/type").toString().contains("null"));
    assertEquals("string", attrs.at("/properties/title/type").asString());
    assertEquals("[A-Z]+", attrs.at("/properties/code/pattern").asString());
    var prefix = "{\"data\":{\"type\":\"articles\",\"id\":\"42\",\"attributes\":";
    for (String attrsJson : List.of("{}", "{\"title\":\"longer than five\"}", "{\"body\":null}")) {
      var request = prefix + attrsJson + "}}";
      checkPayload("/paths/~1articles~1{id}/patch/requestBody", mapper.readTree(request), true);
      var result = exchange("PATCH", "/articles/42", request, 200);
      checkPayload("/paths/~1articles~1{id}/patch/responses/200", result, true);
      assertEquals(attrsJson.contains("null"), result.at("/data/attributes/body").isNull());
    }
    for (String attrsJson :
        List.of(
            "{\"title\":null}",
            "{\"title\":\"" + "x".repeat(201) + "\"}",
            "{\"body\":\"" + "x".repeat(13) + "\"}")) {
      var request = prefix + attrsJson + "}}";
      checkPayload("/paths/~1articles~1{id}/patch/requestBody", mapper.readTree(request), false);
      var error = exchange("PATCH", "/articles/42", request, 400);
      checkPayload("/paths/~1articles~1{id}/patch/responses/400", error, true);
    }
  }

  @Test
  void idExamplesStayStringsDespiteJavaSchemaTypes() {
    var clientId = payload("/paths/~1manual/post/requestBody").at("/properties/id");
    assertEquals("Client ID", clientId.path("description").asString());
    assertEquals("string", clientId.path("type").asString());
    assertEquals(mapper.valueToTree("5"), clientId.path("example"));

    var input = payload("/paths/~1articles~1{id}/patch/requestBody");
    assertTrue(input.path("required").values().contains(mapper.valueToTree("id")));
    var articleId = input.at("/properties/id");
    assertEquals("string", articleId.path("type").asString());
    assertEquals("Article number", articleId.path("description").asString());
    assertEquals(mapper.valueToTree("42"), articleId.path("example"));
    assertFalse(articleId.has("format"));

    var id = payload("/paths/~1books/get/responses/200").at("/properties/id");
    assertEquals("string", id.path("type").asString());
    assertEquals("Book number", id.path("description").asString());
    assertEquals(mapper.valueToTree(List.of("1", "7")), id.path("examples"));
    assertEquals(id, payload("/paths/~1books/post/requestBody").at("/properties/id"));
    assertEquals(id, payload("/paths/~1titles~1{id}/patch/requestBody").at("/properties/id"));
    assertPlainString(payload("/paths/~1books~1{id}/patch/requestBody").at("/properties/id"));
  }

  @Test
  void classMappings() throws Exception {
    var output =
        payload("/paths/~1books/get/responses/200")
            .at("/properties/attributes/properties/display-title");
    assertTrue(output.isObject());
    assertFalse(output.has("maxLength"));
    assertFalse(output.has("pattern"));
    assertEquals(
        "News",
        exchange("GET", "/books", null, 200).at("/data/attributes/display-title").asString());
    var create = payload("/paths/~1books/post/requestBody").at("/properties/attributes");
    assertEquals("display-title", create.at("/required/0").asString());
    assertEquals(10, create.at("/properties/display-title/maxLength").asInt());
    var prefix = "{\"data\":{\"type\":\"books\",\"id\":\"1\",\"attributes\":";
    for (String attrs : List.of("{}", "{\"display-title\":\"Title\"}")) {
      var request = prefix + attrs + "}}";
      int status = attrs.equals("{}") ? 400 : 200;
      checkPayload("/paths/~1books/post/requestBody", mapper.readTree(request), status == 200);
      var response = exchange("POST", "/books", request, status);
      checkPayload("/paths/~1books/post/responses/" + status, response, true);
    }
    var title = payload("/paths/~1titles~1{id}/patch/requestBody").at("/properties/attributes");
    assertFalse(title.has("required"));
    assertEquals("string", title.at("/properties/display-title/type").asString());
    exchange("PATCH", "/titles/1", prefix + "{\"display-title\":\"Longer than ten\"}}}", 200);
    exchange("PATCH", "/titles/1", prefix + "{\"display-title\":null}}}", 400);
    var patch = payload("/paths/~1books~1{id}/patch/requestBody").at("/properties/attributes");
    assertFalse(patch.has("required"));
    assertEquals(4, patch.at("/properties/title/maxLength").asInt());
    assertEquals("string", patch.at("/properties/summary/type").asString());
    assertFalse(patch.at("/properties/summary").has("maxLength"));
    for (String attrs : List.of("{}", "{\"title\":\"Book\",\"summary\":\"Hi\"}")) {
      exchange("PATCH", "/books/1", prefix + attrs + "}}", 200);
    }
    for (String attrs :
        List.of("{\"title\":null}", "{\"summary\":null}", "{\"title\":\"Title\"}")) {
      exchange("PATCH", "/books/1", prefix + attrs + "}}", 400);
    }
  }

  @Test
  void listAndOrdinary() throws Exception {
    var response = exchange("GET", "/articles", null, 200);
    checkPayload("/paths/~1articles/get/responses/200", response, true);
    assertEquals(1, response.at("/meta/total").asInt());
    assertEquals("/articles", response.at("/links/self").asString());
    assertTrue(response.at("/links/prev").isNull());
    assertEquals("/articles/42", response.at("/data/0/links/self").asString());
    assertEquals(
        "/articles/42/author",
        response.at("/data/0/relationships/author/links/related/href").asString());
    assertEquals("people", response.at("/data/0/relationships/author/data/type").asString());
    var author = "/properties/relationships/properties/author/properties/data/properties/id";
    var list = payload("/paths/~1articles/get/responses/200");
    var id = resolve(spec, list.path("items")).at(author);
    assertEquals("string", id.path("type").asString());
    assertEquals("uuid", id.path("format").asString());
    assertEquals("Contributor ID", id.path("description").asString());
    assertEquals(response.at("/data/0/relationships/author/data/id"), id.path("example"));
    assertEquals(id, payload("/paths/~1articles/post/requestBody").at(author));
    assertEquals(id, spec.at("/components/schemas/JsonApi.Person.ResponseResource/properties/id"));
    assertEquals("array", list.path("type").asString());
    assertFalse(
        resolve(spec, list.path("items"))
            .at("/properties/relationships/properties/author/properties/data/additionalProperties")
            .asBoolean(true));
    var flat =
        exchange(
            "GET", "/ordinary?include=unknown&fields%5Barticles%5D=body&sort=-title", null, 200);
    assertEquals("News", flat.path("title").asString());
    assertFalse(flat.has("data"));
    assertFalse(spec.at("/paths/~1ordinary/get").has("parameters"));
    assertTrue(spec.at("/components/schemas/Article/properties/title").isObject());
    assertFalse(spec.at("/components/schemas/Article/properties").has("attributes"));
    assertEquals(
        "#/components/schemas/Article",
        spec.at("/paths/~1ordinary/get/responses/200/content/*~1*/schema/$ref").asString());
  }

  @Test
  void linkValuesFollowTheWireFormat() {
    var path = "/paths/~1articles/get/responses/200";
    var document = resolve(spec, jsonApi(spec.at(path)).path("schema"));
    var links = document.at("/properties/links");
    var article = resolve(spec, payload(path).path("items"));
    assertEquals(links, article.at("/properties/links"));
    assertEquals(links, article.at("/properties/relationships/properties/author/properties/links"));
    assertEquals("uri-reference", links.at("/additionalProperties/oneOf/0/format").asString());
    var object = resolve(spec, links.at("/additionalProperties/oneOf/1"));
    assertEquals("uri-reference", object.at("/properties/href/format").asString());
    checkPayload(
        path,
        mapper.readTree(
            """
            {"data":[],"links":{"alternate":"./feed","ext:more":{"href":"?more","describedby":"/docs"}}}
            """),
        true);
    for (String invalid :
        List.of("42", "{}", "{\"href\":null}", "{\"href\":\"/x\",\"describedby\":{}}")) {
      checkPayload(
          path, mapper.readTree("{\"data\":[],\"links\":{\"self\":" + invalid + "}}"), false);
    }
  }

  @Test
  void paginationOnlyConstrainsTheSelectedOperation() throws Exception {
    assertFalse(queryParameters(spec.at("/paths/~1paged/get")).containsKey("sort"));
    var path = "/paths/~1paged/get/responses/200";
    var paged = jsonApi(spec.at(path)).path("schema");
    var generic = jsonApi(spec.at("/paths/~1articles/get/responses/200")).path("schema");
    assertTrue(generic.has("$ref"));
    assertEquals(generic, paged.at("/allOf/0"));
    var links = paged.at("/properties/links");
    assertEquals(
        Set.of("self", "first", "last", "prev", "next"), links.path("properties").propertyNames());
    assertEquals(mapper.readTree("[\"first\",\"last\",\"self\"]"), links.path("required"));
    var first = exchange("GET", "/paged", null, 200);
    var last = exchange("GET", first.at("/links/next").asString(), null, 200);
    checkPayload(path, first, true);
    checkPayload(path, last, true);
    checkPayload(path, exchange("GET", "/articles", null, 200), false);
  }

  @Test
  void includedResourcesFollowTheConfiguredPolicy() throws Exception {
    var queries = queryParameters(spec.at("/paths/~1sections/get"));
    assertEquals(
        Set.of(
            "fields[sections]",
            "fields[articles]",
            "fields[people]",
            "fields[editorial-cards]",
            "include"),
        queries.keySet());
    var response = exchange("GET", "/sections?include=lead.author", null, 200);
    checkPayload("/paths/~1sections/get/responses/200", response, true);
    assertEquals(2, response.path("included").size());
    var links =
        payload("/paths/~1sections/get/responses/200").at("/properties/relationships/properties");
    assertEquals(
        payload("/paths/~1books/get/responses/200").at("/properties/id"),
        links.at("/book/properties/data/properties/id"));
    assertEquals("7", response.at("/data/relationships/book/data/id").asString());
    assertPlainString(links.at("/draft/properties/data/properties/id"));
    assertEquals("9", response.at("/data/relationships/draft/data/id").asString());
    assertTrue(links.has("lead"));
    assertFalse(links.has("parent"));
    assertEquals("1", response.at("/data/relationships/parent/data/id").asString());
    assertEquals(List.of("articles", "editorial-cards", "people"), includedTypes("sections"));
    assertEquals(List.of("books", "people"), includedTypes("articles"));
    exchange("GET", "/sections?include=book", null, 400);
  }

  @Test
  void responseQueriesSurviveAnUnsupportedCreateMapping() throws Exception {
    var create = spec.at("/paths/~1sections/post");
    assertEquals(queryParameters(spec.at("/paths/~1sections/get")), queryParameters(create));
    assertTrue(create.at("/requestBody/content").has("application/json"));
    var response =
        exchange(
            "POST",
            "/sections?include=cards&fields%5Bsections%5D=cards&fields%5Beditorial-cards%5D=headline",
            "{\"data\":{\"type\":\"sections\",\"id\":\"2\"}}",
            200);
    assertEquals(Set.of("cards"), response.at("/data/relationships").propertyNames());
    assertEquals("1", response.at("/data/relationships/cards/data/0/id").asString());
    assertEquals(Set.of("headline"), response.at("/included/0/attributes").propertyNames());
    assertEquals("News", response.at("/included/0/attributes/headline").asString());
  }

  @Test
  void includeDepthIsAReadTimeQueryErrorForGetAndHead() throws Exception {
    for (String method : List.of("GET", "HEAD")) {
      var atLimit = exchange(method, "/sections?include=lead.author", null, 200);
      var overDepth = exchange(method, "/sections?include=parent.lead.author", null, 400);
      if ("GET".equals(method)) {
        assertEquals(2, atLimit.path("included").size());
        var error = overDepth.at("/errors/0");
        assertEquals("DISALLOWED_INCLUDE_PATH", error.path("code").asString());
        assertEquals("include", error.at("/source/parameter").asString());
      }
    }
  }

  private List<String> includedTypes(String resource) {
    var response = spec.at("/paths/~1" + resource + "/get/responses/200");
    var included = resolve(spec, jsonApi(response).path("schema")).at("/properties/included");
    assertFalse(included.has("maxItems"));
    return included
        .at("/items/oneOf")
        .valueStream()
        .map(choice -> resolve(spec, choice).at("/properties/type/enum/0").asString())
        .sorted()
        .toList();
  }

  @Test
  void linkage() throws Exception {
    var one = payload("/paths/~1author/get/responses/200");
    assertEquals("object", one.path("type").asString());
    assertPlainString(one.at("/properties/id"));
    assertPlainString(one.at("/properties/lid"));
    assertEquals("people", exchange("GET", "/author", null, 200).at("/data/type").asString());
    var replace = payload("/paths/~1author/patch/requestBody");
    assertEquals(replace, payload("/paths/~1author/patch/responses/200"));
    assertTrue(replace.path("type").toString().contains("null"));
    var empty = exchange("PATCH", "/author", "{\"data\":null}", 200);
    checkPayload("/paths/~1author/patch/responses/200", empty, true);
    assertTrue(empty.path("data").isNull());
    exchange("PATCH", "/author", "{\"data\":[]}", 400);
    var many = payload("/paths/~1editors/get/responses/200");
    assertEquals("array", many.path("type").asString());
    assertEquals("string", resolve(spec, many.path("items")).at("/properties/id/type").asString());
    var editors = exchange("GET", "/editors", null, 200);
    checkPayload("/paths/~1editors/get/responses/200", editors, true);
    assertTrue(editors.path("data").isEmpty());
    for (String method : List.of("patch", "post", "delete")) {
      var path = "/paths/~1editors/" + method;
      assertEquals(many, payload(path + "/requestBody"));
      assertEquals(many, payload(path + "/responses/2XX"));
      var body =
          method.equals("patch")
              ? "{\"data\":[]}"
              : "{\"data\":[{\"type\":\"people\",\"id\":\"1\",\"meta\":{\"n\":1}}]}";
      assertEquals(
          mapper.readTree(body), exchange(method.toUpperCase(Locale.ROOT), "/editors", body, 200));
    }
    exchange("PATCH", "/editors", "{\"data\":null}", 400);
    assertFalse(spec.at("/paths/~1followers/post/responses/204").has("content"));
    assertEquals(many, payload("/paths/~1followers/post/requestBody"));
    exchange("POST", "/followers", "{\"data\":[]}", 204);
  }

  @Test
  void errors() throws Exception {
    var errors = spec.at("/components/schemas/JsonApi.ErrorDocument");
    var item = errors.at("/properties/errors/items/properties");
    assertEquals("string", item.at("/source/properties/pointer/type").asString());
    assertEquals("string", item.at("/status/type").asString());
    assertPlainString(item.path("id"));
    assertFalse(item.has("additionalMembers"));
    assertFalse(errors.at("/properties").has("envelope"));
    assertFalse(errors.at("/properties/errors").has("maxItems"));
    for (String path :
        List.of(
            "articles/post/responses/403",
            "articles/post/responses/415",
            "articles~1{id}/patch/responses/409",
            "books~1{id}/patch/responses/409",
            "editors/patch/responses/400",
            "author/get/responses/406",
            "denied/get/responses/403",
            "unavailable/get/responses/default")) {
      assertReference("JsonApi.ErrorDocument", spec.at("/paths/~1" + path));
    }
    assertFalse(spec.at("/paths/~1books/post/responses").has("403"));
    assertFalse(spec.at("/paths/~1editors/patch/responses").has("409"));
    assertFalse(spec.at("/paths/~1denied/get/responses").has("200"));
    assertFalse(spec.at("/paths/~1unavailable/get/responses").has("503"));
    assertEquals(1, spec.at("/paths/~1ordinary/get/responses").size());
    assertFalse(jsonApi(spec.at("/paths/~1denied/get/responses/403")).has("example"));
    var denied = exchange("GET", "/denied", null, 403);
    checkPayload("/paths/~1denied/get/responses/403", denied, true);
    assertEquals("PRIVATE", denied.at("/errors/0/code").asString());
    assertEquals("/denied", denied.at("/links/self").asString());
    assertEquals("/schema", denied.at("/errors/0/links/about/describedby/href").asString());
    assertEquals("en", denied.at("/errors/0/links/about/hreflang/0").asString());
    var links = errors.at("/properties/links");
    assertEquals(links, item.path("links"));
    assertEquals(
        links, spec.at("/components/schemas/JsonApi.Article.ResponseResource/properties/links"));
    exchange("GET", "/unavailable", null, 503);
  }

  @Test
  void protocolExamplesMatchHttpResponses() throws Exception {
    assertErrorExample(
        "/paths/~1articles/get/responses/400",
        exchange("GET", "/articles?include=author..name", null, 400));
    var forbidden =
        exchange(
            "POST",
            "/articles",
            "{\"data\":{\"type\":\"articles\",\"id\":\"42\",\"attributes\":{\"title\":\"Hi\"}}}",
            403);
    assertErrorExample("/paths/~1articles/post/responses/403", forbidden);
    assertErrorExample("/paths/~1author/get/responses/406", exchange("GET", "/author", null, 406));
    assertErrorExample(
        "/paths/~1articles/post/responses/415", exchange("POST", "/articles", "{}", 415));
    assertErrorExample(
        "/paths/~1books~1{id}/patch/responses/409",
        exchange("PATCH", "/books/1", "{\"data\":{\"type\":\"books\",\"id\":\"2\"}}", 409));
  }

  private void assertErrorExample(String path, JsonNode response) {
    var example = jsonApi(spec.at(path)).path("example");
    assertEquals(response, example, path);
    assertEquals(1, example.path("errors").size());
    checkPayload(path, example, true);
  }

  @Test
  void overridesAndGaps() throws Exception {
    assertReference("JsonApi.ErrorDocument", spec.at("/paths/~1unsupported/post/responses/400"));
    assertFalse(jsonApi(spec.at("/paths/~1unsupported/post/responses/400")).has("example"));
    assertFalse(spec.at("/paths/~1unsupported/post/responses").has("415"));
    var fallback = spec.at("/paths/~1unsupported/post/requestBody/content");
    assertTrue(fallback.has("application/json"));
    assertFalse(fallback.has(JsonApi.MEDIA_TYPE));
    assertEquals(
        "#/components/schemas/NewArticle",
        fallback.at("/application~1json/schema/$ref").asString());
    assertTrue(
        spec.at("/paths/~1unsupported/post/responses/200/content/*~1*/schema/$ref").isString());
    assertEquals(
        "name",
        payload("/paths/~1format/post/requestBody")
            .at("/properties/attributes/required/0")
            .asString());
    exchange(
        "POST",
        "/format",
        "{\"data\":{\"type\":\"articles\",\"id\":\"1\",\"attributes\":{\"count\":1,\"name\":\"News\"}}}",
        200);
    var value = exchange("GET", "/format", null, 200).at("/data/attributes/count");
    assertEquals(mapper.valueToTree("9"), value);
    var count =
        payload("/paths/~1format/get/responses/200").at("/properties/attributes/properties/count");
    assertFalse(count.has("type"));
    assertEquals("Count as text", count.path("description").asString());
    assertEquals(value, count.path("example"));
    var earlier = spec.at("/paths/~1earlier/get/responses/200");
    assertTrue(jsonApi(earlier).at("/examples/owned/value/app").asBoolean());
    assertTrue(data(spec, earlier).isObject());
    assertEquals("Current article", earlier.path("description").asString());
    assertReference("JsonApiErrorResponse", spec.at("/paths/~1earlier/get/responses/422"));
  }

  @Test
  void customResponseSchemaPreservesResourceQueries() throws Exception {
    var operation = spec.at("/paths/~1custom/get");
    var custom = jsonApi(operation.at("/responses/200"));
    assertEquals("Custom body", custom.at("/schema/description").asString());
    assertTrue(custom.at("/examples/mine/value/data").isNull());
    assertEquals(
        Set.of("include", "fields[articles]", "fields[people]", "fields[books]"),
        queryParameters(operation).keySet());
    var response =
        exchange(
            "GET",
            "/custom?include=author&fields%5Barticles%5D=title,author&fields%5Bpeople%5D=name",
            null,
            200);
    assertEquals(Set.of("title"), response.at("/data/attributes").propertyNames());
    assertEquals("Ada", response.at("/included/0/attributes/name").asString());
  }

  @Test
  void customResponseWithoutResourceMetadataKeepsRequestAndErrors() throws Exception {
    var operation = spec.at("/paths/~1custom/post");
    assertEquals(
        "Custom result",
        jsonApi(operation.at("/responses/200")).at("/schema/description").asString());
    assertFalse(operation.has("parameters"));
    for (var status : List.of("400", "406", "415")) {
      assertReference("JsonApi.ErrorDocument", operation.at("/responses/" + status));
    }
    var body =
        """
        {"data":{"type":"articles","attributes":{"title":"Hello"}}}
        """;
    checkPayload("/paths/~1custom/post/requestBody", mapper.readTree(body), true);
    var result = exchange("POST", "/custom", body, 200);
    assertEquals("Hello", result.at("/data/attributes/title").asString());
    exchange("POST", "/custom", "{\"title\":\"Hello\"}", 400);
  }

  @Test
  void explicitSchemasAndRequiredMode() {
    var customSuccess = spec.at("/paths/~1custom-success-schema/get/responses/200");
    assertEquals("Application-owned article schema", customSuccess.path("description").asString());
    assertEquals(
        "#/components/schemas/Article",
        customSuccess.at("/content/application~1json/schema/$ref").asString());
    assertFalse(customSuccess.at("/content").has(JsonApi.MEDIA_TYPE));

    var describedError = spec.at("/paths/~1described-error/get/responses/400");
    assertEquals("Invalid article", describedError.path("description").asString());
    assertReference("JsonApi.ErrorDocument", describedError);
    for (String path : List.of("explicit", "operation")) {
      var post = spec.at("/paths/~1" + path + "/post");
      assertReference("Article", post.at("/responses/200"));
      assertReference("NewArticle", post.path("requestBody"));
    }
    assertReference("JsonApiErrorResponse", spec.at("/paths/~1operation/post/responses/422"));
    for (String endpoint : List.of("customized", "customized-error")) {
      var error = spec.at("/paths/~1" + endpoint + "/get/responses/422");
      assertEquals("Customized invalid", error.path("description").asString());
      assertReference("JsonApiErrorResponse", error);
      assertEquals(
          "#/components/schemas/JsonApiErrorResponse",
          spec.at("/paths/~1" + endpoint + "/get/responses/400/content/*~1*/schema/$ref")
              .asString());
    }
    for (String message : List.of("requestBody", "responses/201")) {
      var data = payload("/paths/~1documents/post/" + message);
      assertFalse(data.path("properties").has("relationships"));
      assertFalse(
          data.path("required")
              .valueStream()
              .anyMatch(key -> key.asString().equals("relationships")));
      var attributes = data.at("/properties/attributes/properties");
      assertEquals("^[A-Z]+$", attributes.at("/requiredMode/pattern").asString());
      assertFalse(attributes.has("hidden"));
    }
    var required =
        payload("/paths/~1documents/post/requestBody").at("/properties/attributes/required");
    assertEquals(
        List.of("autoRequired", "legacy", "requiredMode"),
        required.valueStream().map(JsonNode::asString).sorted().toList());
  }

  @Test
  void relationshipPresenceAndLinkageNullabilityAreIndependent() throws Exception {
    var path = "/paths/~1assignments/post/requestBody";
    var links = payload(path).at("/properties/relationships");
    assertEquals("[\"editor\"]", links.path("required").toString());
    var request =
        """
        {"data":{"type":"articles","relationships":{"author":{"data":%s},"editor":{"data":null}}}}
        """;
    var author =
        """
        {"type":"people","id":"11111111-1111-4111-8111-111111111111"}
        """;
    var assigned = request.formatted(author);
    checkPayload(path, mapper.readTree(assigned), true);
    exchange("POST", "/assignments", assigned, 200);
    var nullAuthor = request.formatted("null");
    checkPayload(path, mapper.readTree(nullAuthor), false);
    exchange("POST", "/assignments", nullAuthor, 400);
  }

  @Test
  void patchReviewerCountsMatchMvcValidation() throws Exception {
    var path = "/paths/~1authors~1{id}/patch/requestBody";
    var linkage =
        payload(path).at("/properties/relationships/properties/reviewers/properties/data");
    var person = "{\"type\":\"people\",\"id\":\"00000000-0000-0000-0000-%012d\"}";
    var reviewers = List.of(person.formatted(1), person.formatted(2), person.formatted(3));
    for (int count = 0; count <= reviewers.size(); count++) {
      var request =
          """
          {"data":{"type":"articles","id":"42","relationships":{"reviewers":{"data":[%s]}}}}
          """
              .formatted(String.join(",", reviewers.subList(0, count)));
      boolean valid = count == 1 || count == 2;
      exchange("PATCH", "/authors/42", request, valid ? 200 : 400);
      checkPayload(path, mapper.readTree(request), valid);
    }
    assertEquals(
        spec.at("/components/schemas/JsonApi.Person.ResponseResource/properties/id"),
        linkage.at("/items/properties/id"));
    assertEquals(1, linkage.path("minItems").asInt());
    assertEquals(2, linkage.path("maxItems").asInt());
  }

  @Test
  void mixedMediaOverridesAreIndependent() {
    for (String message : List.of("requestBody", "responses/200")) {
      var media = jsonApi(spec.at("/paths/~1manual/post/" + message));
      assertEquals("vendor", media.at("/examples/shared/value").asString());
      assertEquals("extra", media.at("/examples/extra/value").asString());
      assertTrue(resolve(spec, media.path("schema")).at("/properties/data").isObject());
    }
    assertEquals(
        "#/components/schemas/NewArticle",
        spec.at("/paths/~1body-schema/post/requestBody/content/application~1json/schema/$ref")
            .asString());
    var path = "/paths/~1mixed/post";
    var request = spec.at(path + "/requestBody/content");
    var response = spec.at(path + "/responses/200/content");
    assertEquals(
        "#/components/schemas/NewArticle", request.at("/application~1xml/schema/$ref").asString());
    assertEquals(
        "#/components/schemas/NewArticle", request.at("/application~1json/schema/$ref").asString());
    assertEquals(
        "#/components/schemas/Article", response.at("/application~1json/schema/$ref").asString());
    assertTrue(request.at("/application~1vnd.api+json/examples/input").isObject());
    assertTrue(response.at("/application~1vnd.api+json/examples/output").isObject());
    assertTrue(payload(path + "/requestBody").isObject(), request::toString);
    assertTrue(payload(path + "/responses/200").isObject(), response::toString);
  }

  @Test
  void applicationStatusesSurviveDynamicResponses() throws Exception {
    var responses = spec.at("/paths/~1custom-status/get/responses");
    assertEquals("Article found", responses.at("/200/description").asString());
    assertFalse(responses.has("2XX"));
    checkPayload(
        "/paths/~1custom-status/get/responses/200",
        exchange("GET", "/custom-status", null, 200),
        true);
    assertFalse(responses.at("/200/content").has("*/*"));
    assertEquals(
        "Other successes",
        spec.at("/paths/~1custom-range/get/responses/2XX/description").asString());
  }

  @Test
  void localExceptionHandlerResponse() throws Exception {
    var body = exchange("GET", "/local-error", null, 400);
    assertEquals("Invalid article", body.at("/errors/0/title").asString());
    var response = spec.at("/paths/~1local-error/get/responses/400");
    assertEquals("Invalid input", response.path("description").asString());
    assertReference("JsonApi.ErrorDocument", response);
    checkPayload("/paths/~1local-error/get/responses/400", body, true);
    assertEquals(body, exchange("GET", "/owned-error", null, 400));
    var owned = spec.at("/paths/~1owned-error/get/responses/400");
    assertEquals("Application error", owned.path("description").asString());
    assertEquals(
        "#/components/schemas/JsonApiErrorResponse",
        owned.at("/content/*~1*/schema/$ref").asString());
  }

  @Test
  void unrelatedComponentsDoNotOverrideProjectedSchemas() throws Exception {
    var group = exchange("GET", "/v3/api-docs/reserved", null, 200);
    validateOpenApi(group);
    var contact = data(group, group.at("/paths/~1contacts/post/requestBody"));
    assertEquals(
        "#/components/schemas/Contact",
        contact.at("/properties/attributes/properties/preferred/$ref").asString());
    assertEquals(
        "Application contact", group.at("/components/schemas/Contact/description").asString());
    assertEquals(1, group.at("/components/schemas/Article/properties/title/maxLength").asInt());
    var operation = group.at("/paths/~1component-collision/get");
    var parameters = operation.path("parameters");
    assertEquals("#/components/parameters/Related", parameters.at("/0/$ref").asString());
    assertFalse(parameters.findValues("name").contains(mapper.valueToTree("include")));
    assertEquals("include", group.at("/components/parameters/Related/name").asString());
    assertEquals(
        queryParameters(spec.at("/paths/~1private-lookup/get")),
        queryParameters(group.at("/paths/~1private-lookup/get")));
    assertEquals(mapper.valueToTree(List.of("PUBLIC", "PRIVATE")), parameters.at("/3/schema/enum"));
    var responses = operation.path("responses");
    var title = data(group, responses.path("200")).at("/properties/attributes/properties/title");
    assertEquals("string", title.path("type").asString());
    assertFalse(title.has("maxLength"));
    var reserved = group.at("/components/schemas/JsonApi.ErrorDocument");
    assertEquals("string", reserved.at("/properties/unrelated/type").asString());
    assertTrue(reserved.at("/properties/errors").isMissingNode());
    var ref = jsonApi(responses.path("400")).at("/schema/$ref").asString();
    assertNotEquals("#/components/schemas/JsonApi.ErrorDocument", ref);
    var name = ref.substring("#/components/schemas/".length());
    assertTrue(group.at("/components/schemas/" + name + "/properties/errors").isObject());
    var link =
        group.at("/components/schemas/" + name + "/properties/links/additionalProperties/oneOf/1");
    var linkRef = link.path("$ref");
    assertTrue(linkRef.isString() && !linkRef.asString().isBlank());
    assertNotEquals("#/components/schemas/JsonApi.LinkObject", linkRef.asString());
    assertEquals(linkRef, resolve(group, link).at("/properties/describedby/oneOf/1/$ref"));
  }

  @Test
  void noteCreationSchemaAndDynamicStatus() {
    var create = spec.at("/paths/~1notes/post");
    assertEquals("Create a note", create.path("summary").asString());
    assertEquals(Set.of("fields[notes]"), queryParameters(create).keySet());
    assertTrue(create.at("/responses/2XX").isObject());
    var note = payload("/paths/~1notes/post/requestBody");
    assertTrue(note.at("/properties/id").isObject());
    assertFalse(note.path("required").toString().contains("id"));
    assertEquals("[\"email\",\"subject\"]", note.at("/properties/attributes/required").toString());
    var fields = note.at("/properties/attributes/properties");
    assertEquals(1, fields.at("/subject/minLength").asInt());
    assertEquals(2, fields.at("/subject/maxLength").asInt());
    assertTrue(fields.path("subject").findValues("pattern").isEmpty());
    assertTrue(fields.at("/state/anyOf").isArray());
    assertEquals("^[a-z]+$", fields.at("/alias/pattern").asString());
    assertEquals(15, fields.at("/alias/maxLength").asInt());
    assertEquals("custom", fields.at("/alias/example").asString());
    assertFalse(fields.path("tag").has("pattern"));
  }

  @Test
  void noteRequestsRespectValidationAndQueryParameters() throws Exception {
    assertEquals(
        Set.of("fields[notes]", "sort"), queryParameters(spec.at("/paths/~1notes/get")).keySet());
    var request =
        "{\"data\":{\"type\":\"notes\",\"id\":\"n1\",\"attributes\":{\"subject\":\"Hi\",\"tag\":\"X\",\"email\":\"a@b.net\",\"alias\":\"custom\"}}}";
    var created = exchange("POST", "/notes?fields%5Bnotes%5D=subject", request, 201);
    assertEquals(Set.of("subject"), created.at("/data/attributes").propertyNames());
    var supplementary = request.replace("Hi", "😀");
    checkPayload("/paths/~1notes/post/requestBody", mapper.readTree(supplementary), true);
    exchange("POST", "/notes", supplementary, 201);
    exchange("POST", "/notes", request.replace("Hi", "😀😀"), 400);
    exchange("POST", "/notes", request.replace("Hi", "A\u0085"), 400);
    exchange("POST", "/notes", request.replace("a@b.net", "invalid"), 400);
    exchange("POST", "/notes", request.replace("custom", "INVALID"), 400);
    exchange("GET", "/notes?sort=-subject,email", null, 200);
  }

  private static Map<String, JsonNode> queryParameters(JsonNode operation) {
    var inputs = new LinkedHashMap<String, JsonNode>();
    for (var item : operation.path("parameters")) {
      assertEquals("query", item.path("in").asString());
      assertNull(inputs.put(item.path("name").asString(), item));
    }
    return inputs;
  }

  @Test
  void standardQueriesFollowTheResourceAndHandler() throws Exception {
    var inputs = queryParameters(spec.at("/paths/~1articles/get"));
    assertEquals(
        Set.of("include", "fields[articles]", "fields[people]", "fields[books]", "sort"),
        inputs.keySet());
    for (var parameter : inputs.values()) {
      assertEquals("form", parameter.path("style").asString());
      assertFalse(parameter.path("explode").asBoolean(true));
      assertEquals("array", parameter.at("/schema/type").asString());
      assertEquals("string", parameter.at("/schema/items/type").asString());
    }
    var url =
        "/articles?include=author,author.book&fields%5Barticles%5D=title,author&fields%5Bpeople%5D=name&sort=-title,id";
    var result = exchange("GET", url, null, 200);
    assertEquals(
        mapper.valueToTree(List.of("DESCENDING title", "ASCENDING id")), result.at("/meta/sort"));
    assertEquals(Set.of("title"), result.at("/data/0/attributes").propertyNames());
    assertEquals(2, result.path("included").size());
    exchange("GET", url + "&sort=id", null, 400);
    assertFalse(spec.at("/paths/~1editors/get").has("parameters"));
    exchange("GET", "/editors?include=author", null, 400);
  }

  @Test
  void searchBindsAndValidatesTypedQueryParameters() throws Exception {
    var inputs = queryParameters(spec.at("/paths/~1search/get"));
    assertEquals(
        Set.of(
            "filter[status]",
            "page[size]",
            "filter[tag]",
            "fields[articles]",
            "fields[people]",
            "fields[books]",
            "include"),
        inputs.keySet());
    var status = Objects.requireNonNull(inputs.get("filter[status]"));
    assertEquals("[\"DRAFT\",\"PUBLISHED\"]", status.at("/schema/enum").toString());
    assertTrue(status.path("required").asBoolean(), status::toString);
    assertEquals("publication", status.at("/schema/format").asString());
    var size = Objects.requireNonNull(inputs.get("page[size]"));
    assertEquals("Page size", size.path("description").asString());
    assertEquals(1, size.at("/schema/minimum").asInt());
    assertEquals(20, size.at("/schema/maximum").asInt());
    var tags = Objects.requireNonNull(inputs.get("filter[tag]"));
    assertEquals("form", tags.path("style").asString());
    assertTrue(tags.path("explode").asBoolean());
    assertEquals("string", tags.at("/schema/items/type").asString());
    assertEquals(3, tags.at("/schema/maxItems").asInt());
    assertTrue(
        tags.path("schema").findValues("pattern").stream()
            .noneMatch(pattern -> pattern.asString().contains("\\S")));
    var search =
        "/search?filter%5Bstatus%5D=DRAFT&page%5Bsize%5D=3"
            + "&filter%5Btag%5D=a&filter%5Btag%5D=b&filter%5Btag%5D=c";
    var result = exchange("GET", search, null, 200);
    assertEquals("DRAFT 3", result.at("/data/attributes/title").asString());
    assertEquals("a|b|c", result.at("/data/attributes/body").asString());
    exchange("GET", search.replace("tag%5D=c", "tag%5D=%C2%A0"), null, 200);
    exchange("GET", "/search?page%5Bsize%5D=3", null, 400);
    exchange("GET", search.replace("size%5D=3", "size%5D=21"), null, 400);
    exchange("GET", search.replace("tag%5D=c", "tag%5D="), null, 400);
    exchange("GET", search + "&filter%5Btag%5D=d", null, 400);
  }

  @Test
  void lookupPreservesTheCustomQuerySchema() throws Exception {
    var lookup = queryParameters(spec.at("/paths/~1lookup/get"));
    assertEquals(
        "sku", Objects.requireNonNull(lookup.get("filter[code]")).at("/schema/format").asString());
    assertEquals(
        "paths", Objects.requireNonNull(lookup.get("include")).at("/schema/format").asString());
    assertTrue(lookup.containsKey("page[number]"));
    var hidden = spec.at("/paths/~1private-lookup/get");
    var visible = queryParameters(hidden);
    assertEquals(
        Set.of("filter[visibility]", "fields[articles]", "fields[people]", "fields[books]"),
        visible.keySet());
    var visibility = Objects.requireNonNull(visible.get("filter[visibility]"));
    assertEquals(mapper.valueToTree(List.of("PUBLIC", "PRIVATE")), visibility.at("/schema/enum"));
    assertEquals(visibility, lookup.get("filter[visibility]"));
    assertReference("JsonApi.ErrorDocument", hidden.at("/responses/400"));
    for (var path : List.of("/lookup", "/private-lookup")) {
      var response =
          exchange(
              "GET",
              path + "?filter%5Bcode%5D=test&page%5Bnumber%5D=2&filter%5Bvisibility%5D=PUBLIC",
              null,
              200);
      assertEquals("test 2 PUBLIC", response.at("/data/attributes/title").asString());
    }
  }

  @Test
  void bodylessDelete() throws Exception {
    var dynamic = spec.at("/paths/~1notes~1{id}/delete/responses");
    assertFalse(dynamic.has("200"));
    assertTrue(dynamic.has("2XX"));
    assertFalse(dynamic.path("2XX").has("content"));
    assertFalse(dynamic.has("415"));
    exchange("DELETE", "/notes/1", null, 204);
    var fixed = spec.at("/paths/~1fixed/delete/responses");
    assertFalse(fixed.has("200"));
    assertTrue(fixed.has("204"));
    assertFalse(fixed.path("204").has("content"));
    exchange("DELETE", "/fixed", null, 204);
    var explicit = spec.at("/paths/~1explicit/delete/responses");
    assertEquals("Removed", explicit.at("/200/description").asString());
    assertFalse(explicit.has("2XX"));
  }

  @Test
  void inputOnlyPatchMembersKeepTheirDeserializationMetadata() throws Exception {
    var path = "/paths/~1input-only~1{id}/patch/requestBody";
    var attributes = payload(path).at("/properties/attributes/properties");
    assertEquals("Editorial note", attributes.at("/note/description").asString());
    assertEquals("Draft", attributes.at("/note/example").asString());
    assertEquals("Short title", attributes.at("/headline/description").asString());
    assertEquals("News", attributes.at("/headline/example").asString());
    assertEquals("Write-only token", attributes.at("/token/description").asString());
    assertTrue(attributes.at("/token/writeOnly").asBoolean());
    assertEquals("string", attributes.at("/tags/items/type").asString());
    assertEquals(3, attributes.at("/tags/items/maxLength").asInt());
    assertEquals("integer", attributes.at("/ranks/items/type").asString());
    assertEquals(0, attributes.at("/ranks/items/minimum").asInt());
    assertEquals(5, attributes.at("/body/maxLength").asInt());

    var prefix = "{\"data\":{\"type\":\"articles\",\"id\":\"42\",\"attributes\":";
    var valid =
        prefix
            + "{\"note\":\"Ada\",\"headline\":\"News\",\"tags\":[\"ab\"],\"ranks\":[1],"
            + "\"token\":\"secret\",\"body\":\"Hi\"}}}";
    checkPayload(path, mapper.readTree(valid), true);
    var patched = exchange("PATCH", "/input-only/42", valid, 200);
    assertEquals("Hi", patched.at("/data/attributes/body").asString());

    // MVC still enforces the Java constraint the explicit item schema overrides.
    var overridden = prefix + "{\"ranks\":[0]}}}";
    var itemError = exchange("PATCH", "/input-only/42", overridden, 400);
    assertEquals("/data/attributes/ranks/0", itemError.at("/errors/0/source/pointer").asString());
    checkPayload(path, mapper.readTree(overridden), true);

    for (String attributesJson :
        List.of("{\"tags\":[\"abcd\"]}", "{\"body\":\"" + "x".repeat(6) + "\"}")) {
      var request = prefix + attributesJson + "}}";
      var error = exchange("PATCH", "/input-only/42", request, 400);
      checkPayload(path, mapper.readTree(request), false);
      checkPayload("/paths/~1input-only~1{id}/patch/responses/400", error, true);
    }
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          /data/attributes/computed | "attributes":{"computed":"Ada"}
          /data/attributes/computed | "attributes":{"computed":null}
          /data/attributes/revision | "attributes":{"revision":"1"}
          /data/attributes/revision | "attributes":{"revision":null}
          /data/relationships/author/data | "relationships":{"author":{"data":null}}
          /data/relationships/author/data | "relationships":{"author":{"data":{"type":"people","id":"11111111-1111-4111-8111-111111111111"}}}
          """)
  void schemaAndHttpRejectSuppliedReadOnlyPatchMembers(String pointer, String member)
      throws Exception {
    var request = "{\"data\":{\"type\":\"articles\",\"id\":\"42\"," + member + "}}";
    checkPayload("/paths/~1input-only~1{id}/patch/requestBody", mapper.readTree(request), false);
    var rejected = exchange("PATCH", "/input-only/42", request, 400);
    assertEquals("NON_DESERIALIZABLE_PROPERTY", rejected.at("/errors/0/code").asString());
    assertEquals(pointer, rejected.at("/errors/0/source/pointer").asString());
  }

  @Test
  void typedPatchSchemaAllowsOmissionAndWritableLinkage() throws Exception {
    var path = "/paths/~1input-only~1{id}/patch/requestBody";
    var resource = payload(path);
    var attributes = resource.at("/properties/attributes/properties");
    assertFalse(attributes.has("computed"));
    assertFalse(attributes.has("revision"));
    assertEquals(
        Set.of("editor"), resource.at("/properties/relationships/properties").propertyNames());

    for (var request :
        List.of(
            "{\"data\":{\"type\":\"articles\",\"id\":\"42\"}}",
            """
            {"data":{"type":"articles","id":"42","relationships":{"editor":{"data":null}}}}
            """,
            """
            {"data":{"type":"articles","id":"42","relationships":{"editor":{
              "data":{"type":"people","id":"11111111-1111-4111-8111-111111111111"}}}}}
            """)) {
      checkPayload(path, mapper.readTree(request), true);
      exchange("PATCH", "/input-only/42", request, 200);
    }
  }

  @Test
  void explicitPatchRequestSchemaTakesPrecedence() {
    var request = jsonApi(spec.at("/paths/~1explicit~1{id}/patch/requestBody"));
    assertEquals("Application PATCH document", request.at("/schema/description").asString());
    assertFalse(request.path("schema").has("$ref"));
  }

  @Test
  void writeOnlyMembersStayOutOfResponseSchemas() throws Exception {
    var path = "/paths/~1drafts~1{id}/get/responses/200";
    var attributes = payload(path).at("/properties/attributes/properties");
    assertTrue(attributes.has("title"));
    assertFalse(attributes.has("token"));
    var document = exchange("GET", "/drafts/1", null, 200);
    checkPayload(path, document, true);
    assertFalse(document.at("/data/attributes").has("token"));
  }

  @Test
  void cascadedMemberWithDifferentGetterAndSetterNamesKeepsRequestGroups() throws Exception {
    for (var path :
        List.of(
            "/paths/~1contacts/post/requestBody", "/paths/~1contacts~1draft/post/requestBody")) {
      var aliased = resolve(spec, payload(path).at("/properties/attributes/properties/aliased"));
      var contact = resolve(spec, aliased.at("/properties/read-contact"));
      assertEquals(mapper.valueToTree(List.of("email")), contact.path("required"), path);
    }
    var body =
        """
        {"data":{"type":"contacts","id":"1","attributes":{"aliased":{"write-contact":%s}}}}
        """;
    var valid = body.formatted("{\"email\":\"a@b.net\"}");
    var missingEmail = body.formatted("{\"phone\":\"123\"}");
    for (var endpoint : List.of("/contacts", "/contacts/draft")) {
      exchange("POST", endpoint, valid, 200);
      exchange("POST", endpoint, missingEmail, 400);
    }
  }

  @Test
  void boundaries() throws Exception {
    var author =
        """
        {"type":"people","id":"11111111-1111-4111-8111-111111111111"}\
        """;
    for (String value : List.of("", "null", author)) {
      var relationship = value.isEmpty() ? "" : "\"author\":{\"data\":" + value + "}";
      var request = "{\"data\":{\"type\":\"articles\",\"relationships\":{" + relationship + "}}}";
      boolean valid = value.equals(author);
      checkPayload("/paths/~1manual/post/requestBody", mapper.readTree(request), valid);
      exchange("POST", "/manual", request, valid ? 200 : 400);
    }
    assertEquals("Manual", spec.at("/paths/~1manual/post/requestBody/description").asString());
    assertEquals(
        "#/components/schemas/Article",
        spec.at("/paths/~1links/get/responses/200/content/*~1*/schema/$ref").asString());
    assertTrue(
        payload("/paths/~1maybe/get/responses/200").path("type").toString().contains("null"));
    assertTrue(exchange("GET", "/maybe", null, 200).path("data").isNull());
    var unsupported = spec.at("/paths/~1maybe-list/get");
    assertEquals(
        Set.of("filter[code]", "page[number]", "filter[visibility]"),
        queryParameters(unsupported).keySet());
    var nullableList = unsupported.at("/responses/200/content");
    assertTrue(nullableList.at("/*~1*/schema/$ref").isString(), nullableList::toString);
    assertFalse(nullableList.has(JsonApi.MEDIA_TYPE));
    var change = payload("/paths/~1authors~1{id}/patch/requestBody");
    assertTrue(change.at("/properties/relationships/properties/author/not").isObject());
    assertTrue(change.at("/properties/attributes/additionalProperties").isBoolean());
  }
}
