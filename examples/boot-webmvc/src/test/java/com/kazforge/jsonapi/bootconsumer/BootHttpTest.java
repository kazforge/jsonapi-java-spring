package com.kazforge.jsonapi.bootconsumer;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiMeta;
import com.kazforge.jsonapi.annotation.JsonApiRelationship;
import com.kazforge.jsonapi.annotation.JsonApiRelationshipMeta;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import com.kazforge.jsonapi.core.model.JsonApiObject;
import com.kazforge.jsonapi.core.model.Link;
import com.kazforge.jsonapi.core.model.Links;
import com.kazforge.jsonapi.core.model.Meta;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.example.boot.ArticleApplication;
import com.kazforge.jsonapi.example.boot.Articles.Article;
import com.kazforge.jsonapi.example.boot.Articles.Person;
import com.kazforge.jsonapi.patch.PatchCommand;
import com.kazforge.jsonapi.patch.PatchPresence;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.JsonApiPatchTarget;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiNullableResponse;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiToOneRelationship;
import jakarta.validation.Valid;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    classes = ArticleApplication.class,
    properties = "spring.mvc.problemdetails.enabled=false",
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
@Import({
  BootHttpTest.Linkage.class,
  BootHttpTest.Commands.class,
  BootHttpTest.Ordinary.class,
  BootHttpTest.NullableResources.class,
  BootHttpTest.ConcreteNullableGeneric.class,
  BootHttpTest.OwnerBoundController.class
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BootHttpTest {
  private static final String API = "application/vnd.api+json";
  private static final String JSON = "application/json";
  private static final String RESOLVED_VALUE = "resolved";
  private static final String UUID_ID = "e22b7e03-1865-4a28-b47d-e599846e254c";
  private static final String PATCH =
      """
      {"data":{"type":"articles","id":"42","attributes":{"title":"Updated"}}}
      """;
  private final HttpClient client = HttpClient.newHttpClient();

  @Value("${local.server.port}")
  int port;

  @Autowired JsonMapper mapper;
  @Autowired Linkage linkage;
  @Autowired Commands commands;

  @AfterAll
  void closeClient() {
    client.close();
  }

  @Test
  void createsAndReadsResourcesWithTheSelectedBootRuntime() throws Exception {
    assertEquals(System.getProperty("boot.expectedVersion"), SpringBootVersion.getVersion());
    var created = exchange("POST", "/articles", PATCH, API, API);
    assertEquals(201, created.statusCode(), created::body);
    assertEquals("/articles/42", created.headers().firstValue("Location").orElseThrow());
    assertEquals("Updated", body(created).at("/data/attributes/title").asString());
    var get = exchange("GET", "/articles/42", "", API, API);
    assertEquals("42", body(get).at("/data/id").asString());
    assertEquals(API, get.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(get.headers().allValues("Vary").contains("Accept"));
    var empty = exchange("GET", "/articles?page%5Bsize%5D=0", "", API, API);
    assertEquals(mapper.readTree("[]"), body(empty).path("data"));
  }

  @Test
  void writesPresentAndAbsentNullableResourceResponses() throws Exception {
    var present = exchange("GET", "/articles/42/author", "", API, API);
    assertEquals(200, present.statusCode(), present::body);
    assertEquals(API, present.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(present.headers().allValues("Vary").contains("Accept"));
    assertEquals("people", body(present).at("/data/type").asString());
    assertEquals("7", body(present).at("/data/id").asString());
    assertEquals("Ada", body(present).at("/data/attributes/name").asString());

    var absent = exchange("GET", "/articles/missing/author", "", API, API);
    assertEquals(200, absent.statusCode(), absent::body);
    assertEquals(API, absent.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(absent.headers().allValues("Vary").contains("Accept"));
    assertTrue(body(absent).has("data"));
    assertTrue(body(absent).path("data").isNull());
    assertFalse(body(absent).has("included"));
    assertFalse(body(absent).has("meta"));
    assertFalse(body(absent).has("links"));
    assertFalse(body(absent).has("jsonapi"));

    var optional = exchange("GET", "/nullable/articles/missing", "", API, API);
    assertTrue(body(optional).path("data").isNull());
    var entity = exchange("GET", "/nullable/articles/missing/entity", "", API, API);
    assertEquals(202, entity.statusCode(), entity::body);
    assertEquals("kept", entity.headers().firstValue("X-Nullable").orElseThrow());
    assertTrue(body(entity).path("data").isNull());
    var presentEntity = exchange("GET", "/nullable/articles/42/entity", "", API, API);
    assertEquals(202, presentEntity.statusCode(), presentEntity::body);
    assertEquals("42", body(presentEntity).at("/data/id").asString());
  }

  @Test
  void appliesIncludeAndFieldsetPolicyToNullableResources() throws Exception {
    var denied = exchange("GET", "/nullable/articles/missing?include=author", "", API, API);
    assertEquals(400, denied.statusCode(), denied::body);
    assertEquals("include", body(denied).at("/errors/0/source/parameter").asString());
    var absentField =
        exchange("GET", "/nullable/articles/missing?fields%5Barticles%5D=title", "", API, API);
    assertTrue(body(absentField).path("data").isNull());
    var presentField =
        exchange("GET", "/nullable/articles/42?fields%5Barticles%5D=title", "", API, API);
    assertEquals("News", body(presentField).at("/data/attributes/title").asString());
  }

  @Test
  void writesNullableResourceEnvelopes() throws Exception {
    var envelope = exchange("GET", "/nullable/articles/missing/envelope", "", API, API);
    assertTrue(body(envelope).path("data").isNull());
    assertEquals("optional", body(envelope).at("/meta/source").asString());
    assertEquals(
        "/nullable/articles/missing/envelope", body(envelope).at("/links/self").asString());
    assertEquals("1.1", body(envelope).at("/jsonapi/version").asString());
    var presentEnvelope = exchange("GET", "/nullable/articles/42/envelope", "", API, API);
    assertEquals("42", body(presentEnvelope).at("/data/id").asString());
    assertEquals("optional", body(presentEnvelope).at("/meta/source").asString());
    var encodedEnvelope = exchange("GET", "/nullable/articles/draft%231/envelope", "", API, API);
    assertEquals(
        "/nullable/articles/draft%231/envelope",
        body(encodedEnvelope).at("/links/self").asString());
  }

  @Test
  void writesGenericNullableResourcesWithResolvedTypes() throws Exception {
    var generic = exchange("GET", "/nullable-generic", "", API, API);
    assertEquals(200, generic.statusCode(), generic::body);
    assertEquals("boxes", body(generic).at("/data/type").asString());
    assertEquals(RESOLVED_VALUE, body(generic).at("/data/attributes/value").asString());
    var genericAbsent = exchange("GET", "/nullable-generic-absent", "", API, API);
    assertTrue(body(genericAbsent).path("data").isNull());
  }

  @Test
  void validatesInheritedNullableMutationEvenWithAbsentData() throws Exception {
    var valid = exchange("POST", "/nullable-generic-absent?fields%5Bboxes%5D=value", "", API, API);
    assertEquals(200, valid.statusCode(), valid::body);
    assertTrue(body(valid).path("data").isNull());

    var invalid = exchange("POST", "/nullable-generic-absent?fields%5Bboxes%5D=bad", "", API, API);
    assertEquals(400, invalid.statusCode(), invalid::body);
    var error = body(invalid).at("/errors/0");
    assertEquals("INVALID_FIELDSET_FIELD", error.path("code").asString());
    assertEquals("fields[boxes]", error.at("/source/parameter").asString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"/inherited-owner", "/explicit-owner"})
  void validatesSelectedMutationWithParameterizedResourceOwner(String path) throws Exception {
    var valid = exchange("POST", path + "?fields%5Bowned%5D=title", "", API, API);
    assertEquals(200, valid.statusCode(), valid::body);
    var data = body(valid).path("data");
    var resource = data.isArray() ? data.path(0) : data;
    assertEquals("owned", resource.path("type").asString());
    assertEquals(RESOLVED_VALUE, resource.at("/attributes/title").asString());

    var invalid = exchange("POST", path + "?fields%5Bowned%5D=unknown", "", API, API);
    assertEquals(400, invalid.statusCode(), invalid::body);
    var error = body(invalid).at("/errors/0");
    assertEquals("INVALID_FIELDSET_FIELD", error.path("code").asString());
    assertEquals("fields[owned]", error.at("/source/parameter").asString());
  }

  @Test
  void resolvesTheGenericOwnerOfAnInheritedControllerMethod() throws Exception {
    var valid = exchange("POST", "/owner-supertype?fields%5Bboxes%5D=value", "", API, API);
    assertEquals(204, valid.statusCode(), valid::body);

    var invalid = exchange("POST", "/owner-supertype?fields%5Bboxes%5D=unknown", "", API, API);
    assertEquals(400, invalid.statusCode(), invalid::body);
    var error = body(invalid).at("/errors/0");
    assertEquals("INVALID_FIELDSET_FIELD", error.path("code").asString());
    assertEquals("fields[boxes]", error.at("/source/parameter").asString());
  }

  @Test
  void selectsOnlyProvenIncludeErrorsOnReads() throws Exception {
    for (String include : List.of("author", "unknown")) {
      var response = exchange("GET", "/articles/42?include=" + include, "", API, API);
      assertEquals(400, response.statusCode(), response::body);
      assertEquals("include", body(response).at("/errors/0/source/parameter").asString());
    }
  }

  @Test
  void rejectsDeniedCreateIncludeThroughBootAutoConfiguration() throws Exception {
    var mutation = exchange("POST", "/articles?include=author", PATCH, API, API);
    assertEquals(400, mutation.statusCode(), mutation::body);
    var error = body(mutation).at("/errors/0");
    assertEquals("DENIED_RELATIONSHIP_INCLUDE", error.path("code").asString());
    assertEquals("include", error.at("/source/parameter").asString());
  }

  @Test
  void validatesPatchPresenceAndTrustedRouteIdentity() throws Exception {
    var updated = exchange("PATCH", "/articles/42", PATCH, API, API);
    assertEquals("Updated", body(updated).at("/data/attributes/title").asString());
    var omitted =
        exchange(
            "PATCH",
            "/articles/42",
            """
            {"data":{"type":"articles","id":"42"}}
            """,
            API,
            API);
    assertEquals("News", body(omitted).at("/data/attributes/title").asString());
    var invalid = exchange("PATCH", "/articles/42", PATCH.replace("\"Updated\"", "null"), API, API);
    assertEquals(400, invalid.statusCode(), invalid::body);
    assertEquals("/data/attributes/title", body(invalid).at("/errors/0/source/pointer").asString());
    var ok = exchange("PATCH", "/groups/other/articles/42", PATCH, API, API);
    assertEquals(204, ok.statusCode(), ok::body);
    assertEquals("", ok.body());
    var conflict = exchange("PATCH", "/groups/42/articles/other", PATCH, API, API);
    assertEquals(409, conflict.statusCode(), conflict::body);
    assertEquals("ENDPOINT_IDENTITY_MISMATCH", body(conflict).at("/errors/0/code").asString());
  }

  @Test
  void omittedReadOnlyMetaAllowsWritableLinkage() throws Exception {
    var response =
        exchange(
            "PATCH",
            "/read-only-meta/42",
            """
            {"data":{"type":"articles","id":"42","relationships":{"author":{"data":null}}}}
            """,
            API,
            API);
    assertEquals(204, response.statusCode(), response::body);
    var changes = commands.lastPatch;
    assertEquals(PatchPresence.present(null), changes.writer);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          /data/meta | "meta":{"draft":true}
          /data/relationships/author/meta | "relationships":{"author":{"data":null,"meta":{"draft":true}}}
          """)
  void rejectsReadOnlyPatchMetaBeforeCallingTheHandler(String pointer, String member)
      throws Exception {
    var previous = commands.lastPatch;
    var request = "{\"data\":{\"type\":\"articles\",\"id\":\"42\"," + member + "}}";
    var response = exchange("PATCH", "/read-only-meta/42", request, API, API);
    assertEquals(400, response.statusCode(), response::body);
    assertEquals(API, response.headers().firstValue("Content-Type").orElseThrow());
    var error = body(response).at("/errors/0");
    assertEquals("NON_DESERIALIZABLE_PROPERTY", error.path("code").asString());
    assertEquals(pointer, error.at("/source/pointer").asString());
    assertFalse(error.has("detail"));
    assertSame(previous, commands.lastPatch);
  }

  @Test
  void bindsWritableResourceAndRelationshipMeta() throws Exception {
    var response =
        exchange(
            "PATCH",
            "/writable-meta/42",
            """
            {"data":{"type":"articles","id":"42","meta":{"draft":true},
              "relationships":{"author":{"data":{"type":"people","id":"7"},"meta":{"lead":false}}}}}
            """,
            API,
            API);
    assertEquals(204, response.statusCode(), response::body);
    var changes = commands.writablePatch;
    assertEquals(PatchPresence.present(Map.of("draft", true)), changes.meta());
    assertEquals(PatchPresence.present(ResourceIdentifier.of("people", "7")), changes.author());
    assertEquals(PatchPresence.present(Map.of("lead", false)), changes.authorMeta());
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"title\":\"Updated\"}", "{\"title\":null}"})
  void invalidPatchDeclarationIsAlwaysAServerError(String attributes) throws Exception {
    var request =
        "{\"data\":{\"type\":\"articles\",\"id\":\"42\",\"attributes\":" + attributes + "}}";
    var response = exchange("PATCH", "/invalid-patch/42", request, API, API);
    assertEquals(500, response.statusCode(), response::body);
    assertEquals(API, response.headers().firstValue("Content-Type").orElseThrow());
    var error = body(response).at("/errors/0");
    assertEquals("RESOURCE_BINDING_FAILED", error.path("code").asString());
    assertFalse(error.has("source"));
    assertFalse(error.has("detail"));
  }

  @Test
  void rejectsWildcardsNestedInGenericArraysAndOwnersBeforePatchBinding() throws Exception {
    String boxesBody = "{\"data\":{\"type\":\"boxes\",\"id\":\"1\",\"attributes\":{}}}";
    String innerBody = "{\"data\":{\"type\":\"inner-items\",\"id\":\"1\",\"attributes\":{}}}";
    int calls = commands.genericPatchCalls.get();
    var expectedError =
        mapper.readTree(
            """
            {"errors":[{"status":"500","code":"RESOURCE_BINDING_FAILED","title":"Internal Server Error"}]}
            """);

    for (var entry :
        List.of(
            Map.entry("/generic-array/command/1", boxesBody),
            Map.entry("/generic-array/direct/1", boxesBody),
            Map.entry("/generic-array/owner-command/1", innerBody))) {
      var response = exchange("PATCH", entry.getKey(), entry.getValue(), API, API);
      assertEquals(500, response.statusCode(), response::body);
      assertEquals(API, response.headers().firstValue("Content-Type").orElseThrow());
      assertEquals(expectedError, body(response));
    }
    assertEquals(calls, commands.genericPatchCalls.get());
  }

  @Test
  void acceptsConcreteGenericArraysOnBothPatchPaths() throws Exception {
    String body = "{\"data\":{\"type\":\"boxes\",\"id\":\"1\",\"attributes\":{}}}";
    int calls = commands.genericPatchCalls.get();

    var command = exchange("PATCH", "/generic-array/command-concrete/1", body, API, API);
    assertEquals(204, command.statusCode(), command::body);
    var direct = exchange("PATCH", "/generic-array/direct-concrete/1", body, API, API);
    assertEquals(204, direct.statusCode(), direct::body);
    assertEquals(calls + 2, commands.genericPatchCalls.get());
  }

  @Test
  void uuidPatchStillComparesRawRouteAndDocumentIds() throws Exception {
    var path = "/uuid/articles/" + UUID_ID;
    var patch = "{\"data\":{\"type\":\"articles\",\"id\":\"%s\"}}";
    assertEquals(204, exchange("PATCH", path, patch.formatted(UUID_ID), API, API).statusCode());

    var conflict =
        exchange("PATCH", path, patch.formatted(UUID_ID.toUpperCase(Locale.ROOT)), API, API);
    assertEquals(409, conflict.statusCode(), conflict::body);
    assertEquals("ENDPOINT_IDENTITY_MISMATCH", body(conflict).at("/errors/0/code").asString());
  }

  @Test
  void rejectsClientIdBeforeUuidConversion() throws Exception {
    var response =
        exchange(
            "POST",
            "/uuid/articles",
            """
            {"data":{"type":"articles","id":"private-not-a-uuid"}}
            """,
            API,
            API);
    assertEquals(403, response.statusCode(), response::body);
    assertEquals(API, response.headers().firstValue("Content-Type").orElseThrow());
    assertEquals(
        mapper.readTree(
            """
            {"errors":[{"status":"403","code":"CLIENT_GENERATED_ID_NOT_ALLOWED",
                        "title":"Client-generated IDs are not allowed","source":{"pointer":"/data/id"}}]}
            """),
        body(response));
  }

  @Test
  void negotiatesOnlyOnMarkedHandlers() throws Exception {
    assertEquals(406, exchange("GET", "/articles/42", "", API, JSON).statusCode());
    assertEquals(415, exchange("POST", "/articles", PATCH, JSON, API).statusCode());
    var ordinary = exchange("POST", "/ordinary", "{\"id\":\"7\",\"title\":\"Plain\"}", JSON, JSON);
    assertEquals(200, ordinary.statusCode(), ordinary::body);
    assertEquals("Plain", body(ordinary).path("title").asString());
    assertFalse(body(ordinary).has("data"));
    assertFalse(ordinary.headers().allValues("Vary").contains("Accept"));
    var invalid = exchange("POST", "/ordinary", "{\"title\":\"\"}", JSON, JSON);
    assertEquals(400, invalid.statusCode());
    assertFalse(body(invalid).has("errors"));
  }

  @Test
  void readsLinkageAndAcceptsAnExplicitToOneClear() throws Exception {
    assertEquals("7", body(exchange("GET", "/linkage", "", API, API)).at("/data/0/id").asString());
    var clear = exchange("PATCH", "/linkage/one", "{\"data\":null}", API, API);
    assertEquals(200, clear.statusCode());
    assertTrue(body(clear).path("data").isNull());
  }

  @Test
  void convertsUuidPathVariablesBeforeInvokingTheLinkageHandler() throws Exception {
    var valid = exchange("GET", "/linkage/" + UUID_ID, "", API, API);
    assertEquals(200, valid.statusCode());
    assertEquals(UUID_ID, body(valid).at("/data/0/id").asString());

    int reads = linkage.reads.get();
    var invalid = exchange("GET", "/linkage/private-value", "", API, API);
    assertEquals(400, invalid.statusCode());
    assertEquals(reads, linkage.reads.get());
    assertEquals(API, invalid.headers().firstValue("Content-Type").orElseThrow());
    assertEquals(
        mapper.readTree(
            """
            {"status":"400","code":"INVALID_ARGUMENT","title":"Invalid request argument"}
            """),
        body(invalid).at("/errors/0"));

    var missing = exchange("GET", "/linkage/00000000-0000-0000-0000-000000000000", "", API, API);
    assertEquals(404, missing.statusCode());
    assertEquals(
        mapper.readTree("{\"status\":\"404\",\"title\":\"Not Found\"}"),
        body(missing).at("/errors/0"));
  }

  @Test
  void writesDeclaredStatusAndHeadersOnlyForMarkedHandlers() throws Exception {
    var limited = exchange("GET", "/linkage/limited", "", API, API);
    assertEquals(429, limited.statusCode());
    assertEquals(API, limited.headers().firstValue("Content-Type").orElseThrow());
    assertEquals("30", limited.headers().firstValue("Retry-After").orElseThrow());
    assertEquals(
        mapper.readTree("{\"status\":\"429\",\"title\":\"Too Many Requests\"}"),
        body(limited).at("/errors/0"));

    var nonstandard = exchange("GET", "/linkage/unavailable", "", API, API);
    assertEquals(499, nonstandard.statusCode());
    assertEquals(
        mapper.readTree("{\"status\":\"499\",\"title\":\"Request failed\"}"),
        body(nonstandard).at("/errors/0"));

    var ordinary = exchange("GET", "/ordinary/unavailable", "", JSON, JSON);
    assertEquals(404, ordinary.statusCode());
    assertFalse(body(ordinary).has("errors"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"PATCH", "POST", "DELETE"})
  void bindsToManyMutationBodies(String method) throws Exception {
    var response =
        exchange(
            method,
            "/linkage",
            """
            {"data":[{"type":"people","id":"9"}]}
            """,
            API,
            API);
    assertEquals(200, response.statusCode(), response::body);
    assertEquals("9", body(response).at("/data/0/id").asString());
  }

  private JsonNode body(HttpResponse<String> response) {
    return mapper.readTree(response.body());
  }

  private HttpResponse<String> exchange(
      String method, String path, String body, String contentType, String accept) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Accept", accept)
            .method(
                method,
                body.isEmpty()
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (!body.isEmpty()) {
      request.header("Content-Type", contentType);
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  @RestController
  @JsonApiEndpoint(
      primaryDataContext = PrimaryDataContext.RELATIONSHIP,
      allowClientGeneratedIds = false)
  static class Linkage {
    private final AtomicInteger reads = new AtomicInteger();

    @GetMapping("/linkage")
    List<ResourceIdentifier> linkage() {
      return List.of(ResourceIdentifier.of("people", "7"));
    }

    @GetMapping("/linkage/{id}")
    List<ResourceIdentifier> byId(@PathVariable("id") UUID id) {
      reads.incrementAndGet();
      if (!UUID_ID.equals(id.toString())) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "private reason");
      }
      return List.of(ResourceIdentifier.of("people", id.toString()));
    }

    @GetMapping("/linkage/limited")
    void limited() {
      var failure = new ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS);
      failure.setDetail("private detail");
      failure.getHeaders().set(HttpHeaders.RETRY_AFTER, "30");
      throw failure;
    }

    @GetMapping("/linkage/unavailable")
    void unavailable() {
      throw new ResponseStatusException(499, "private reason", null);
    }

    @PatchMapping("/linkage/one")
    JsonApiToOneRelationship clear(@RequestBody JsonApiToOneRelationship value) {
      return value;
    }

    @RequestMapping(
        path = "/linkage",
        method = {RequestMethod.PATCH, RequestMethod.POST, RequestMethod.DELETE})
    List<ResourceIdentifier> change(@RequestBody List<ResourceIdentifier> value) {
      return value;
    }
  }

  @JsonApiResource(type = "articles")
  static class ReadOnlyMeta {
    @JsonApiId public String id;

    @JsonProperty("author")
    @JsonApiRelationship
    public PatchPresence<ResourceIdentifier> writer;

    @JsonApiMeta
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public PatchPresence<Map<String, Boolean>> getMeta() {
      return PatchPresence.omitted();
    }

    @JsonApiRelationshipMeta(relationship = "writer")
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public PatchPresence<Map<String, Boolean>> getAuthorMeta() {
      return PatchPresence.omitted();
    }
  }

  @JsonApiResource(type = "articles")
  record WritableMeta(
      @JsonApiId String id,
      @JsonApiRelationship PatchPresence<ResourceIdentifier> author,
      @JsonApiMeta PatchPresence<Map<String, Boolean>> meta,
      @JsonApiRelationshipMeta(relationship = "author")
          PatchPresence<Map<String, Boolean>> authorMeta) {}

  @JsonApiResource(type = "articles")
  @JsonIgnoreProperties("title")
  static class InvalidPatch {
    @JsonApiId public String id;

    @JsonApiAttribute
    public void setTitle(PatchPresence<String> title) {
      fail("Ignored setter must not be called");
    }
  }

  @RestController
  @JsonApiEndpoint
  static class Commands {
    private final AtomicInteger genericPatchCalls = new AtomicInteger();
    private volatile ReadOnlyMeta lastPatch;
    private volatile WritableMeta writablePatch;

    @PatchMapping("/read-only-meta/{id}")
    @JsonApiPatchTarget("articles")
    ResponseEntity<Void> readOnlyMeta(@RequestBody ReadOnlyMeta changes) {
      lastPatch = changes;
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/writable-meta/{id}")
    @JsonApiPatchTarget("articles")
    ResponseEntity<Void> writableMeta(@RequestBody WritableMeta changes) {
      writablePatch = changes;
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/invalid-patch/{id}")
    @JsonApiPatchTarget("articles")
    ResponseEntity<Void> invalidPatch(@RequestBody InvalidPatch changes) {
      return ResponseEntity.noContent().build();
    }

    @PostMapping("/uuid/articles")
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    ResponseEntity<Void> create(@RequestBody UuidArticle article) {
      assertNull(article.id());
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/groups/{id}/articles/{articleId}")
    @JsonApiPatchTarget(value = "articles", idVariable = "articleId")
    ResponseEntity<Void> command(@RequestBody PatchCommand<Article> command) {
      assertEquals("42", command.identity());
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/uuid/articles/{id}")
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    @JsonApiPatchTarget("articles")
    ResponseEntity<Void> uuidPatch(@PathVariable("id") UUID id, @RequestBody UuidArticle changes) {
      assertEquals(id, changes.id());
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/generic-array/command/{id}")
    @JsonApiPatchTarget("boxes")
    ResponseEntity<Void> commandWildcardArray(
        @RequestBody PatchCommand<NullableBox<List<? extends String>[]>> command) {
      assertNotNull(command);
      genericPatchCalls.incrementAndGet();
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/generic-array/direct/{id}")
    @JsonApiPatchTarget("boxes")
    ResponseEntity<Void> directWildcardArray(
        @RequestBody NullableBox<List<? extends String>[]> changes) {
      assertNotNull(changes);
      genericPatchCalls.incrementAndGet();
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/generic-array/command-concrete/{id}")
    @JsonApiPatchTarget("boxes")
    ResponseEntity<Void> commandConcreteArray(
        @RequestBody PatchCommand<NullableBox<List<String>[]>> command) {
      assertNotNull(command);
      genericPatchCalls.incrementAndGet();
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/generic-array/direct-concrete/{id}")
    @JsonApiPatchTarget("boxes")
    ResponseEntity<Void> directConcreteArray(@RequestBody NullableBox<List<String>[]> changes) {
      assertNotNull(changes);
      genericPatchCalls.incrementAndGet();
      return ResponseEntity.noContent().build();
    }

    @PatchMapping("/generic-array/owner-command/{id}")
    @JsonApiPatchTarget("inner-items")
    ResponseEntity<Void> commandWildcardOwner(
        @RequestBody PatchCommand<Outer<? extends CharSequence>.Inner> command) {
      assertNotNull(command);
      genericPatchCalls.incrementAndGet();
      return ResponseEntity.noContent().build();
    }
  }

  public static class Outer<T> {
    @JsonApiResource(type = "inner-items")
    public class Inner {
      @SuppressWarnings("unused")
      public T ownerValue;

      @JsonApiId public String id;

      @JsonApiAttribute public String name;
    }
  }

  @JsonApiResource(type = "articles")
  record UuidArticle(@JsonApiId UUID id) {}

  @RestController
  @JsonApiEndpoint
  @RequestMapping("/nullable/articles")
  static class NullableResources {
    @GetMapping("/{id}")
    JsonApiNullableResponse<Article> optional(@PathVariable("id") String id) {
      return JsonApiNullableResponse.of("42".equals(id) ? article(id) : null);
    }

    @GetMapping("/{id}/entity")
    ResponseEntity<JsonApiNullableResponse<Article>> entity(@PathVariable("id") String id) {
      return ResponseEntity.accepted()
          .header("X-Nullable", "kept")
          .body(JsonApiNullableResponse.of("42".equals(id) ? article(id) : null));
    }

    @GetMapping("/{id}/envelope")
    JsonApiNullableResponse<Article> envelope(@PathVariable("id") String id) {
      String self =
          UriComponentsBuilder.fromPath("/nullable/articles")
              .pathSegment(id, "envelope")
              .build()
              .encode()
              .toUriString();
      return JsonApiNullableResponse.of("42".equals(id) ? article(id) : null)
          .withMeta(Meta.of(Map.of("source", "optional")))
          .withLinks(Links.ofLinks(Map.of("self", new Link.StringLink(self))))
          .withJsonApi(JsonApiObject.ofVersion("1.1"));
    }

    private static Article article(String id) {
      return new Article(id, "News", new Person("7", "Ada"));
    }
  }

  abstract static class NullableGeneric<T> {
    abstract T nullableValue();

    @GetMapping("/nullable-generic")
    JsonApiNullableResponse<NullableBox<T>> present() {
      return JsonApiNullableResponse.of(new NullableBox<>("1", nullableValue()));
    }

    @RequestMapping(
        path = "/nullable-generic-absent",
        method = {RequestMethod.GET, RequestMethod.POST})
    JsonApiNullableResponse<NullableBox<T>> absent() {
      return JsonApiNullableResponse.of(null);
    }

    @PostMapping("/inherited-owner")
    ResponseEntity<List<Owner<T>.Resource>> inheritedOwner() {
      return ResponseEntity.ok(List.of(new Owner<>(nullableValue()).new Resource()));
    }
  }

  public static class Owner<T> {
    private final T title;

    Owner(T title) {
      this.title = title;
    }

    public class Base {
      @PostMapping("/owner-supertype")
      public ResponseEntity<NullableBox<T>> mutation() {
        return ResponseEntity.noContent().build();
      }
    }

    @JsonApiResource(type = "owned")
    public class Resource {
      @JsonApiId
      public String getId() {
        return "1";
      }

      @JsonApiAttribute
      public String getTitle() {
        return String.valueOf(title);
      }
    }
  }

  @RestController
  @JsonApiEndpoint
  static class OwnerBoundController extends Owner<String>.Base {
    OwnerBoundController() {
      new Owner<String>(RESOLVED_VALUE).super();
    }
  }

  @RestController
  @JsonApiEndpoint
  static class ConcreteNullableGeneric extends NullableGeneric<String> {
    @Override
    String nullableValue() {
      return RESOLVED_VALUE;
    }

    @PostMapping("/explicit-owner")
    ResponseEntity<Owner<String>.Resource> explicitOwner() {
      return ResponseEntity.ok(new Owner<>(RESOLVED_VALUE).new Resource());
    }
  }

  @RestController
  static class Ordinary {
    @PostMapping("/ordinary")
    Article ordinary(@Valid @RequestBody Article article) {
      return article;
    }

    @GetMapping("/ordinary/unavailable")
    void unavailable() {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "private reason");
    }
  }
}
