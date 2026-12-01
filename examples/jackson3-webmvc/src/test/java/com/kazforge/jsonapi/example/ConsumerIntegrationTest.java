package com.kazforge.jsonapi.example;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiLocalId;
import com.kazforge.jsonapi.annotation.JsonApiRelationship;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiNullableResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.SpringVersion;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ConsumerIntegrationTest {
  private static final String JSON_API = "application/vnd.api+json";
  private final JsonMapper mapper = JsonMapper.builder().build();
  private AnnotationConfigWebApplicationContext context;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(
        ConsumerConfiguration.class, NullableArticleController.class, DraftController.class);
    context.refresh();
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @AfterEach
  void close() {
    context.close();
  }

  @Test
  void createsWithoutAnIdAndSerializesTheBoundAttributes() throws Exception {
    JsonNode body =
        body(
            mvc.perform(
                    post("/articles")
                        .contentType(JSON_API)
                        .accept(JSON_API)
                        .content(
                            """
                            {"data":{"type":"articles","attributes":{"title":"Created without ID"}}}
                            """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/articles/42"))
                .andExpect(header().string("Vary", "Accept"))
                .andExpect(content().contentType(JSON_API))
                .andReturn());
    assertEquals("articles", body.at("/data/type").asString());
    assertEquals("42", body.at("/data/id").asString());
    assertEquals("Created without ID", body.at("/data/attributes/title").asString());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        """
        "lid":"draft-1","relationships":{"author":{"data":{"type":"people","id":"7"}}},
        """
      })
  void draftWithoutPersistentIdReachesHandler(String members) throws Exception {
    mvc.perform(
            post("/drafts")
                .contentType(JSON_API)
                .content(
                    """
                    {"data":{"type":"articles",%s"attributes":{"title":"First draft"}}}
                    """
                        .formatted(members)))
        .andExpect(status().isCreated());
    Draft draft = Objects.requireNonNull(context.getBean(DraftController.class).lastDraft);
    assertEquals("First draft", draft.title());
    if (!members.isEmpty()) {
      assertEquals("draft-1", draft.localId());
      assertEquals(ResourceIdentifier.of("people", "7"), draft.author());
    }
  }

  @Test
  void primaryIdIsForbiddenBeforeDtoConstructionOrValidation() throws Exception {
    int constructions = Draft.constructions.get();
    var result =
        mvc.perform(
                post("/drafts")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"data":{"type":"articles","id":"private-id","attributes":{"title":""}}}
                        """))
            .andExpect(status().isForbidden())
            .andExpect(content().contentType(JSON_API))
            .andReturn();
    assertEquals(
        mapper.readTree(
            """
            {"errors":[{"status":"403","code":"CLIENT_GENERATED_ID_NOT_ALLOWED",
                        "title":"Client-generated IDs are not allowed","source":{"pointer":"/data/id"}}]}
            """),
        body(result));
    assertEquals(constructions, Draft.constructions.get());
    assertNull(context.getBean(DraftController.class).lastDraft);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "{\"data\":{\"type\":\"articles\",\"id\":17}} | UNEXPECTED_TOKEN",
        "{\"data\":{\"type\":\"people\",\"id\":\"7\"}} | RESOURCE_TYPE_MISMATCH",
        "{\"data\":[{\"type\":\"articles\",\"id\":\"7\"}]} | AGGREGATE_VALIDATION"
      })
  void invalidCreateDocumentsRetainTheirDiagnostics(String input, String code) throws Exception {
    var result =
        mvc.perform(post("/drafts").contentType(JSON_API).content(input))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertEquals(code, body(result).at("/errors/0/code").asString());
    assertNull(context.getBean(DraftController.class).lastDraft);
  }

  @Test
  void acceptedDraftRetainsValidationSource() throws Exception {
    var result =
        mvc.perform(
                post("/drafts")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"data":{"type":"articles","attributes":{"title":""}}}
                        """))
            .andExpect(status().isBadRequest())
            .andReturn();
    var error = body(result).at("/errors/0");
    assertEquals("INVALID_FIELD", error.path("code").asString());
    assertEquals("/data/attributes/title", error.at("/source/pointer").asString());
    assertNull(context.getBean(DraftController.class).lastDraft);
  }

  @Test
  void createsWithAnIdentifierFreeDto() throws Exception {
    mvc.perform(
            post("/server-identified-drafts")
                .contentType(JSON_API)
                .content(
                    """
                    {"data":{"type":"articles","attributes":{"title":"First draft"}}}
                    """))
        .andExpect(status().isCreated());
    assertEquals(
        new DraftCreateRequest("First draft"),
        context.getBean(DraftController.class).lastDraftCreateRequest);
  }

  @Test
  void rejectsPrimaryIdForAnIdentifierFreeDtoWithoutInvokingHandler() throws Exception {
    var result =
        mvc.perform(
                post("/server-identified-drafts")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"data":{"type":"articles","id":"7","attributes":{"title":"First draft"}}}
                        """))
            .andExpect(status().isForbidden())
            .andExpect(content().contentType(JSON_API))
            .andReturn();
    var error = body(result).at("/errors/0");
    assertEquals("CLIENT_GENERATED_ID_NOT_ALLOWED", error.path("code").asString());
    assertEquals("/data/id", error.at("/source/pointer").asString());
    assertNull(context.getBean(DraftController.class).lastDraftCreateRequest);
  }

  @Test
  void methodAnnotationRestoresDefaultAllowOnRejectingController() throws Exception {
    var result =
        mvc.perform(
                post("/identified-drafts")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"data":{"type":"articles","id":"client-1","attributes":{"title":"First draft"}}}
                        """))
            .andExpect(status().isOk())
            .andReturn();
    assertEquals("client-1", body(result).at("/data/id").asString());
  }

  @ParameterizedTest
  @CsvSource({
    "7, /articles/7",
    "draft#1, /articles/draft%231",
    "draft 1, /articles/draft%201",
    "draft/1, /articles/draft%2F1",
    "draft%1, /articles/draft%251"
  })
  void preservesSuppliedIdsAndEncodesLocationSegments(String id, String location) throws Exception {
    JsonNode body =
        body(
            mvc.perform(
                    post("/articles")
                        .contentType(JSON_API)
                        .accept(JSON_API)
                        .content(
                            """
                            {"data":{"type":"articles","id":"%s","attributes":{"title":"Client ID"}}}
                            """
                                .formatted(id)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", location))
                .andReturn());
    assertEquals(id, body.at("/data/id").asString());
    assertEquals("Client ID", body.at("/data/attributes/title").asString());
  }

  @Test
  void writesOrdinaryDtoAndListResponses() throws Exception {
    JsonNode one =
        body(
            mvc.perform(get("/articles/42").accept(JSON_API))
                .andExpect(status().isOk())
                .andExpect(content().contentType(JSON_API))
                .andExpect(header().string("Vary", "Accept"))
                .andReturn());
    assertEquals("Hello JSON:API", one.at("/data/attributes/title").asString());
    JsonNode many =
        body(mvc.perform(get("/articles").accept(JSON_API)).andExpect(status().isOk()).andReturn());
    assertTrue(many.path("data").isArray());
    assertEquals(one.path("data"), many.path("data").get(0));
    JsonNode empty =
        body(
            mvc.perform(get("/articles/empty").accept(JSON_API))
                .andExpect(status().isOk())
                .andReturn());
    assertTrue(empty.path("data").isArray());
    assertEquals(0, empty.path("data").size());
  }

  @Test
  void writesNullableRelatedResourcesThroughTheRealRuntime() throws Exception {
    JsonNode present =
        body(
            mvc.perform(get("/articles/42/author").accept(JSON_API))
                .andExpect(status().isOk())
                .andExpect(content().contentType(JSON_API))
                .andExpect(header().string("Vary", "Accept"))
                .andReturn());
    assertEquals("people", present.at("/data/type").asString());
    assertEquals("7", present.at("/data/id").asString());
    assertEquals("Ada", present.at("/data/attributes/name").asString());

    JsonNode absent =
        body(
            mvc.perform(get("/articles/missing/author").accept(JSON_API))
                .andExpect(status().isOk())
                .andExpect(content().contentType(JSON_API))
                .andReturn());
    assertTrue(absent.has("data"));
    assertTrue(absent.path("data").isNull());
  }

  @Test
  void writesTypedNullableResourcesThroughTheRealRuntime() throws Exception {
    JsonNode present =
        body(
            mvc.perform(get("/nullable/articles/42").accept(JSON_API))
                .andExpect(status().isOk())
                .andExpect(content().contentType(JSON_API))
                .andExpect(header().string("Vary", "Accept"))
                .andReturn());
    assertEquals("42", present.at("/data/id").asString());
    assertEquals("Hello JSON:API", present.at("/data/attributes/title").asString());

    JsonNode absent =
        body(
            mvc.perform(get("/nullable/articles/missing").accept(JSON_API))
                .andExpect(status().isOk())
                .andExpect(content().contentType(JSON_API))
                .andReturn());
    assertTrue(absent.has("data"));
    assertTrue(absent.path("data").isNull());
    assertFalse(absent.has("included"));
  }

  @Test
  void appliesIncludeAndFieldsetPolicyToNullableResources() throws Exception {
    JsonNode included =
        body(
            mvc.perform(get("/nullable/articles/missing?include=editor").accept(JSON_API))
                .andExpect(status().isOk())
                .andReturn());
    assertTrue(included.path("included").isArray());
    assertEquals(0, included.path("included").size());

    JsonNode emptyInclude =
        body(
            mvc.perform(get("/nullable/articles/missing?include=").accept(JSON_API))
                .andExpect(status().isOk())
                .andReturn());
    assertTrue(emptyInclude.path("included").isArray());
    assertEquals(0, emptyInclude.path("included").size());

    var invalid =
        mvc.perform(get("/nullable/articles/missing?include=unknown").accept(JSON_API))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertEquals("include", body(invalid).at("/errors/0/source/parameter").asString());

    JsonNode absentField =
        body(
            mvc.perform(
                    get("/nullable/articles/missing")
                        .queryParam("fields[articles]", "title")
                        .accept(JSON_API))
                .andExpect(status().isOk())
                .andReturn());
    assertTrue(absentField.path("data").isNull());
    JsonNode presentField =
        body(
            mvc.perform(
                    get("/nullable/articles/42")
                        .queryParam("fields[articles]", "title")
                        .accept(JSON_API))
                .andExpect(status().isOk())
                .andReturn());
    assertEquals("Hello JSON:API", presentField.at("/data/attributes/title").asString());
    assertFalse(presentField.path("data").has("relationships"));
  }

  @Test
  void writesNullableResponseEntitiesThroughTheRealRuntime() throws Exception {
    JsonNode entity =
        body(
            mvc.perform(get("/nullable/articles/missing/entity").accept(JSON_API))
                .andExpect(status().isAccepted())
                .andExpect(header().string("X-Nullable", "kept"))
                .andReturn());
    assertTrue(entity.path("data").isNull());
    JsonNode presentEntity =
        body(
            mvc.perform(get("/nullable/articles/42/entity").accept(JSON_API))
                .andExpect(status().isAccepted())
                .andExpect(header().string("X-Nullable", "kept"))
                .andReturn());
    assertEquals("42", presentEntity.at("/data/id").asString());
  }

  @Test
  void realRuntimeErrorsAreTransportedAsJsonApiDocuments() throws Exception {
    assertError(
        mvc.perform(post("/articles").contentType(JSON_API).content("{private"))
            .andExpect(status().isBadRequest())
            .andReturn(),
        "400");
    assertError(
        mvc.perform(get("/articles").accept("application/xml"))
            .andExpect(status().isNotAcceptable())
            .andReturn(),
        "406");
    assertError(
        mvc.perform(post("/articles").contentType("application/json").content("{}"))
            .andExpect(status().isUnsupportedMediaType())
            .andReturn(),
        "415");
  }

  @Test
  void anOmittedRequiredAttributeHasNoFabricatedSource() throws Exception {
    var result =
        mvc.perform(
                post("/articles")
                    .contentType(JSON_API)
                    .content("{\"data\":{\"type\":\"articles\"}}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(JSON_API))
            .andReturn();
    JsonNode error = body(result).at("/errors/0");
    assertEquals("INVALID_FIELD", error.path("code").asString());
    assertFalse(error.has("source"));
  }

  @Test
  void leavesUnmarkedEndpointsToSpring() throws Exception {
    JsonNode ordinary =
        body(
            mvc.perform(get("/ordinary").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/json"))
                .andReturn());
    assertEquals("ordinary MVC", ordinary.path("message").asString());
    assertFalse(ordinary.has("data"));
    assertEquals(System.getProperty("spring.consumerVersion"), SpringVersion.getVersion());
  }

  private JsonNode body(MvcResult result) {
    return mapper.readTree(result.getResponse().getContentAsByteArray());
  }

  private void assertError(MvcResult result, String status) throws Exception {
    assertEquals(JSON_API, result.getResponse().getContentType());
    JsonNode body = body(result);
    assertEquals(status, body.at("/errors/0/status").asString());
    assertFalse(body.has("data"));
    assertFalse(result.getResponse().getContentAsString().contains("private"));
  }

  @JsonApiResource(type = "articles")
  record Draft(
      @JsonApiLocalId @Nullable String localId,
      @JsonApiAttribute @NotBlank String title,
      @JsonApiRelationship @Nullable ResourceIdentifier author) {
    private static final AtomicInteger constructions = new AtomicInteger();

    Draft {
      constructions.incrementAndGet();
    }
  }

  @JsonApiResource(type = "articles")
  record DraftCreateRequest(@JsonApiAttribute String title) {}

  @RestController
  @JsonApiEndpoint(allowClientGeneratedIds = false)
  static class DraftController {
    private @Nullable Draft lastDraft;
    private @Nullable DraftCreateRequest lastDraftCreateRequest;

    @PostMapping("/drafts")
    ResponseEntity<Void> create(@Valid @RequestBody Draft draft) {
      lastDraft = draft;
      return ResponseEntity.status(201).build();
    }

    @PostMapping("/identified-drafts")
    @JsonApiEndpoint
    Article identified(@RequestBody Article article) {
      return article;
    }

    @PostMapping("/server-identified-drafts")
    ResponseEntity<Void> createWithServerAssignedId(@RequestBody DraftCreateRequest input) {
      lastDraftCreateRequest = input;
      return ResponseEntity.status(201).build();
    }
  }

  @RestController
  @JsonApiEndpoint
  static class NullableArticleController {
    @GetMapping("/nullable/articles/{id}")
    JsonApiNullableResponse<Article> optional(@PathVariable("id") String id) {
      return JsonApiNullableResponse.of("42".equals(id) ? article(id) : null);
    }

    @GetMapping("/nullable/articles/{id}/entity")
    ResponseEntity<JsonApiNullableResponse<Article>> entity(@PathVariable("id") String id) {
      return ResponseEntity.accepted()
          .header("X-Nullable", "kept")
          .body(JsonApiNullableResponse.of("42".equals(id) ? article(id) : null));
    }

    private static Article article(String id) {
      return new Article(id, "Hello JSON:API");
    }
  }
}
