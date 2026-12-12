package com.kazforge.jsonapi.example;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiPatchPresence;
import com.kazforge.jsonapi.annotation.JsonApiRelationship;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import com.kazforge.jsonapi.core.model.ResourceIdentifier;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import com.kazforge.jsonapi.mapping.RelationshipLinkage;
import com.kazforge.jsonapi.mapping.ResourceReference;
import com.kazforge.jsonapi.mapping.ResourceReference.ById;
import com.kazforge.jsonapi.patch.PatchPresence;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResponse;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PatchIntegrationTest {
  private static final String JSON_API = "application/vnd.api+json";
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final UUID PERSON_ID = UUID.fromString("62ac9888-74c3-4789-a1bf-27589c64bc7a");
  private static final UUID RESERVED_ID = new UUID(0, 0);
  private AnnotationConfigWebApplicationContext context;
  private ValidationController controller;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(ConsumerConfiguration.class, ValidationController.class);
    context.refresh();
    controller = context.getBean(ValidationController.class);
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @AfterEach
  void close() {
    context.close();
  }

  @Test
  void ordinaryAttributesKeepFalseAndZeroAndReplacePlainObjects() throws Exception {
    patchAttributes(
            "ordinary",
            """
            {"featured":false,"priority":0}
            """)
        .andExpect(status().isNoContent());
    assertEquals(new OrdinaryPatch("42", false, 0, null), controller.ordinary);

    patchAttributes(
            "ordinary",
            """
            {"byline":{"name":"Ada","credit":null}}
            """)
        .andExpect(status().isNoContent());
    assertEquals(new OrdinaryPatch("42", null, null, new Byline("Ada", null)), controller.ordinary);

    assertValidation(
        patchAttributes("ordinary", "{\"priority\":-1}"),
        "INVALID_FIELD",
        Set.of("/data/attributes/priority"));
  }

  @Test
  void mixedAttributesBindPresenceAtEachStructuredLevel() throws Exception {
    patchAttributes(
            "mixed",
            """
            {"title":null,"layout":{"page~/count":0}}
            """)
        .andExpect(status().isNoContent());
    assertEquals(
        new MixedPatch("42", PatchPresence.present(null), new Layout(0, PatchPresence.omitted())),
        controller.mixed);

    patchAttributes(
            "mixed",
            """
            {"layout":{"caption":"Updated"}}
            """)
        .andExpect(status().isNoContent());
    assertEquals(
        new MixedPatch(
            "42", PatchPresence.omitted(), new Layout(null, PatchPresence.present("Updated"))),
        controller.mixed);
  }

  @Test
  void applicationWrapperDistinguishesOmissionNullAndValueAlongsideBuiltInPresence()
      throws Exception {
    patchAttributes(
            "custom",
            """
            {"featured":false,"title":"Updated","caption":null,"priority":0}
            """)
        .andExpect(status().isNoContent());

    var patch = Objects.requireNonNull(controller.custom);
    assertFalse(Objects.requireNonNull(patch.featured()));
    assertEquals(PatchPresence.present("Updated"), patch.title());
    assertEquals(new Field<>(false, null), patch.credit());
    assertEquals(new Field<>(true, null), patch.caption());
    assertEquals(new Field<>(true, 0), patch.priority());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          ordinary | {"featured":null} | /data/attributes/featured
          mixed | {"layout":{"page~/count":null}} | /data/attributes/layout/page~0~1count
          """)
  void rejectsExplicitNullAtTheOrdinaryWireMember(String route, String attributes, String pointer)
      throws Exception {
    var response =
        patchAttributes(route, attributes)
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(JSON_API))
            .andReturn()
            .getResponse();
    var error = MAPPER.readTree(response.getContentAsByteArray()).at("/errors/0");
    assertEquals("UNSUPPORTED_ATTRIBUTE_VALUE", error.path("code").asString());
    assertEquals(pointer, error.at("/source/pointer").asString());
    assertFalse(error.has("detail"));
    assertNull(controller.ordinary);
    assertNull(controller.mixed);
  }

  @Test
  void conversionToNullIsNotAnExplicitNullEvenWhenAnotherMemberIsNull() throws Exception {
    var result =
        patchAttributes(
                "mixed",
                """
                {"title":null,"layout":{"page~/count":""}}
                """)
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentType(JSON_API))
            .andReturn();
    var failure =
        assertInstanceOf(
            JsonApiMappingException.class,
            Objects.requireNonNull(result.getResolvedException()).getCause());
    assertEquals(MappingDiagnostic.UNSUPPORTED_ATTRIBUTE_VALUE, failure.diagnostic());
    var error = MAPPER.readTree(result.getResponse().getContentAsByteArray()).at("/errors/0");
    assertEquals("RESOURCE_BINDING_FAILED", error.path("code").asString());
    assertFalse(error.has("source"));
    assertFalse(error.has("detail"));
    assertNull(controller.mixed);
  }

  private ResultActions patchAttributes(String route, String attributes) throws Exception {
    return mvc.perform(
        patch("/" + route + "/articles/42")
            .contentType(JSON_API)
            .content(
                """
                {"data":{"type":"articles","id":"42","attributes":%s}}
                """
                    .formatted(attributes)));
  }

  @Test
  void bindsPresenceDtoAndUsesEachRequestsRouteIdentity() throws Exception {
    for (String id : List.of("42", "43")) {
      var response =
          mvc.perform(
                  patch("/articles/" + id)
                      .contentType(JSON_API)
                      .content(
                          """
                          {"data":{"type":"articles","id":"%s","attributes":{"title":null}}}
                          """
                              .formatted(id)))
              .andExpect(status().isOk())
              .andExpect(content().contentType(JSON_API))
              .andReturn()
              .getResponse();
      var data = MAPPER.readTree(response.getContentAsByteArray()).path("data");
      assertEquals(id, data.path("id").asString());
      assertTrue(data.at("/attributes/title").isNull());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"Updated", "\u00a0"})
  void returnsTheUpdatedArticle(String title) throws Exception {
    var response =
        mvc.perform(
                patch("/articles/42")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"data":{"type":"articles","id":"42","attributes":{"title":"%s"}}}
                        """
                            .formatted(title)))
            .andExpect(status().isOk())
            .andExpect(content().contentType(JSON_API))
            .andReturn()
            .getResponse();
    var body = MAPPER.readTree(response.getContentAsByteArray());
    assertEquals("articles", body.at("/data/type").asString());
    assertEquals("42", body.at("/data/id").asString());
    assertEquals(title, body.at("/data/attributes/title").asString());
  }

  @Test
  void bindsOnlyPrimaryChangesWhenIncludedIsPresent() throws Exception {
    var response =
        mvc.perform(
                patch("/articles/42")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"data":{"type":"articles","id":"42","relationships":{
                          "editor":{"data":{"type":"people","id":"9"}}}},
                         "included":[{"type":"people","id":"9","attributes":{"unknown":"not a PATCH DTO"}}]}
                        """))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    var body = MAPPER.readTree(response.getContentAsByteArray());
    assertEquals("Hello JSON:API", body.at("/data/attributes/title").asString());
    assertEquals("9", body.at("/data/relationships/editor/data/id").asString());
    assertFalse(body.has("included"));
  }

  @Test
  void bindsIdentifierFreeCreateWithNativeReferencesAndWrappedMeta() throws Exception {
    mvc.perform(
            post("/typed/articles")
                .contentType(JSON_API)
                .content(
                    """
                    {"data":{"type":"articles","relationships":{
                      "author":{"data":{"type":"people","id":"%1$s"}},
                      "reviewers":{"data":[{"type":"people","id":"%1$s"}]},
                      "editor":{"data":{"type":"people","id":"%1$s","meta":{"rank":2}}}
                    }},"included":[{"type":"people","id":"%1$s","attributes":{"name":"Ada"}}]}
                    """
                        .formatted(PERSON_ID)))
        .andExpect(status().isCreated());

    var input = Objects.requireNonNull(controller.lastTypedCreate);
    assertEquals(PERSON_ID, input.author().id());
    assertEquals(List.of(ResourceReference.ofId(PERSON_ID)), input.reviewers());
    var editor = Objects.requireNonNull(input.editor());
    assertEquals(ResourceReference.ofId(PERSON_ID), editor.target());
    assertEquals(new EditorMeta(2), editor.meta());
  }

  @Test
  void bindsTypedPatchWithRouteIdentityAndDistinctRelationshipPresence() throws Exception {
    mvc.perform(typedPatch("42", "")).andExpect(status().isNoContent());
    var omitted = Objects.requireNonNull(controller.lastTypedPatch);
    assertEquals("42", omitted.id());
    assertTrue(omitted.author().isOmitted());
    assertTrue(omitted.reviewers().isOmitted());

    mvc.perform(
            typedPatch(
                "42",
                """
                ,"relationships":{"author":{"data":null},"reviewers":{"data":[]}}
                """))
        .andExpect(status().isNoContent());
    var cleared = Objects.requireNonNull(controller.lastTypedPatch);
    assertEquals(PatchPresence.present(null), cleared.author());
    assertEquals(PatchPresence.present(List.of()), cleared.reviewers());

    mvc.perform(
            typedPatch(
                "42",
                """
                ,"relationships":{"author":{"data":{"type":"people","id":"%1$s"}},
                                  "reviewers":{"data":[{"type":"people","id":"%1$s"}]}}
                """
                    .formatted(PERSON_ID)))
        .andExpect(status().isNoContent());
    var supplied = Objects.requireNonNull(controller.lastTypedPatch);
    assertEquals(PatchPresence.present(ResourceReference.ofId(PERSON_ID)), supplied.author());
    assertEquals(
        PatchPresence.present(List.of(ResourceReference.ofId(PERSON_ID))), supplied.reviewers());

    var conflict =
        mvc.perform(typedPatch("43", ""))
            .andExpect(status().isConflict())
            .andReturn()
            .getResponse();
    assertEquals(
        "ENDPOINT_IDENTITY_MISMATCH",
        MAPPER.readTree(conflict.getContentAsByteArray()).at("/errors/0/code").asString());
    assertSame(supplied, controller.lastTypedPatch);
  }

  @Test
  void locatesValidationErrorsOnToOneAndIndexedReferenceIds() throws Exception {
    assertValidation(
        mvc.perform(
            post("/typed/articles")
                .contentType(JSON_API)
                .content(
                    """
                    {"data":{"type":"articles","relationships":{
                      "author":{"data":{"type":"people","id":"%1$s"}},
                      "reviewers":{"data":[{"type":"people","id":"%2$s"},{"type":"people","id":"%1$s"}]}
                    }}}
                    """
                        .formatted(RESERVED_ID, PERSON_ID))),
        "INVALID_FIELD",
        Set.of("/data/relationships/author/data/id", "/data/relationships/reviewers/data/1/id"));
    assertNull(controller.lastTypedCreate);
  }

  @Test
  void locatesValidationErrorOnSuppliedTypedPatchReferenceId() throws Exception {
    assertValidation(
        mvc.perform(
            typedPatch(
                "42",
                """
                ,"relationships":{"author":{"data":{"type":"people","id":"%s"}}}
                """
                    .formatted(RESERVED_ID))),
        "INVALID_FIELD",
        Set.of("/data/relationships/author/data/id"));
    assertNull(controller.lastTypedPatch);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          "lid":"private-lid" | UNSUPPORTED_REFERENCE_LOCAL_ID
          "meta":{"value":"private-meta"} | UNSUPPORTED_REFERENCE_IDENTIFIER_META
          """)
  void rejectsUnsupportedTypedLinkageBeforeCreateOrPatch(String extraMember, String code)
      throws Exception {
    String relationships =
        """
        ,"relationships":{"author":{"data":{"type":"people","id":"%s",%s}}}
        """
            .formatted(PERSON_ID, extraMember);
    var create =
        post("/typed/articles")
            .contentType(JSON_API)
            .content("{\"data\":{\"type\":\"articles\"" + relationships + "}}");
    for (var request : List.of(create, typedPatch("42", relationships))) {
      var response =
          mvc.perform(request)
              .andExpect(status().isBadRequest())
              .andExpect(content().contentType(JSON_API))
              .andReturn()
              .getResponse();
      var error = MAPPER.readTree(response.getContentAsByteArray()).at("/errors/0");
      assertEquals(code, error.path("code").asString());
      assertFalse(error.has("source"));
      assertFalse(error.has("detail"));
      assertFalse(response.getContentAsString().contains("private"));
    }
    assertNull(controller.lastTypedCreate);
    assertNull(controller.lastTypedPatch);
  }

  private static MockHttpServletRequestBuilder typedPatch(String id, String members) {
    return patch("/typed/articles/42")
        .contentType(JSON_API)
        .content("{\"data\":{\"type\":\"articles\",\"id\":\"" + id + "\"" + members + "}}");
  }

  @ParameterizedTest
  @CsvSource({"people,42", "articles,43"})
  void identityConflictsAre409(String type, String id) throws Exception {
    assertError(
        "/articles/42",
        "{\"data\":{\"type\":\"%s\",\"id\":\"%s\"}}".formatted(type, id),
        409,
        "ENDPOINT_IDENTITY_MISMATCH");
  }

  @Test
  void translatesReadMappingAndSpringValidationFailures() throws Exception {
    assertError("/articles/42", "{private", 400, "MALFORMED_JSON");
    assertError("/articles/42", "{\"data\":[]}", 400, "AGGREGATE_VALIDATION");
    assertError(
        "/articles/42",
        """
        {"data":{"type":"articles","id":"42","attributes":{"private":1}}}
        """,
        400,
        "UNKNOWN_PATCH_MEMBER");
    assertValidation(
        mvc.perform(
            patch("/articles/42")
                .contentType(JSON_API)
                .content(
                    """
                    {"data":{"type":"articles","id":"42","attributes":{"title":"\u2003"}}}
                    """)),
        "INVALID_FIELD",
        Set.of("/data/attributes/title"));
  }

  @Test
  void createValidationUsesRenamedIndexedMembers() throws Exception {
    assertValidation(
        mvc.perform(
            post("/validation/articles")
                .contentType(JSON_API)
                .content(
                    """
                    {"data":{"type":"articles","attributes":{
                      "manuscript":{"entries":[{"wire~/value":"ok"},{"wire~/value":" "}]}
                    }}}
                    """)),
        "INVALID_FIELD",
        Set.of("/data/attributes/manuscript/entries/1/wire~0~1value"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          "attributes":{"section":{"entries":[{"wire~/value":" "}]}} | INVALID_FIELD | /data/attributes/section/entries/0/wire~0~1value
          "attributes":{"section":{}} | INVALID_FIELD | /data/attributes/section
          "relationships":{"editor":{"data":null}} | INVALID_FIELD | /data/relationships/editor/data
          "attributes":{} | INVALID_RESOURCE | /data
          """)
  void patchValidatesSuppliedValuesAndObjectPolicy(String supplied, String code, String pointer)
      throws Exception {
    assertValidation(
        mvc.perform(
            patch("/validation/articles/42")
                .contentType(JSON_API)
                .content("{\"data\":{\"type\":\"articles\",\"id\":\"42\"," + supplied + "}}")),
        code,
        Set.of(pointer));
  }

  @Test
  void invalidPatchSelectionPrecedesBindingAndKeepsState() throws Exception {
    var before = Map.copyOf(controller.titles.values);
    for (String body : List.of(patchTitle("42"), "{malformed")) {
      var response =
          mvc.perform(
                  patch("/mutation/articles/42")
                      .contentType(JSON_API)
                      .content(body)
                      .queryParam("include", "author")
                      .queryParam("fields[articles]", "title")
                      .queryParam("fields[people]", "unknown"))
              .andExpect(status().isBadRequest())
              .andExpect(content().contentType(JSON_API))
              .andReturn()
              .getResponse();
      var error = MAPPER.readTree(response.getContentAsByteArray()).at("/errors/0");
      assertEquals("INVALID_FIELDSET_FIELD", error.path("code").asString());
      assertEquals("fields[people]", error.at("/source/parameter").asString());
      assertFalse(error.path("source").has("pointer"));
    }
    mvc.perform(
            patch("/mutation/articles/42")
                .contentType(JSON_API)
                .content(patchTitle("43"))
                .queryParam("include", "author"))
        .andExpect(status().isConflict());
    assertEquals(0, controller.mutationCalls);
    assertEquals(0, controller.titles.calls);
    assertEquals(before, controller.titles.values);
  }

  @Test
  void writesValidPatchAndKeepsEmptySelectionsDistinct() throws Exception {
    var patch = patch("/mutation/articles/42").contentType(JSON_API).content(patchTitle("42"));
    var absent =
        MAPPER.readTree(
            mvc.perform(patch)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    assertFalse(absent.has("included"));
    assertEquals("Saved", absent.at("/data/0/attributes/title").asString());

    var empty =
        MAPPER.readTree(
            mvc.perform(
                    patch("/mutation/articles/42")
                        .contentType(JSON_API)
                        .content(patchTitle("42"))
                        .queryParam("include", "")
                        .queryParam("fields[articles]", ""))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    assertEquals(MAPPER.readTree("[]"), empty.path("included"));
    assertFalse(empty.at("/data/0").has("attributes"));

    var compound =
        MAPPER.readTree(
            mvc.perform(
                    patch("/mutation/articles/42")
                        .contentType(JSON_API)
                        .content(patchTitle("42"))
                        .queryParam("include", "author")
                        .queryParam("fields[articles]", "author")
                        .queryParam("fields[people]", "name"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    assertEquals("Ada", compound.at("/included/0/attributes/name").asString());
    assertEquals(3, controller.mutationCalls);
    assertEquals(3, controller.titles.calls);
    assertEquals(Map.of("42", "Saved"), controller.titles.values);
  }

  private static String patchTitle(String id) {
    return """
    {"data":{"type":"articles","id":"%s","attributes":{"title":"Saved"}}}
    """
        .formatted(id);
  }

  @Test
  void rejectsInvalidFieldsOnAnEmptyDeclaredCollection() throws Exception {
    var response =
        mvc.perform(post("/mutation/empty").queryParam("fields[articles]", "unknown"))
            .andExpect(status().isBadRequest())
            .andReturn()
            .getResponse();
    assertEquals(
        "fields[articles]",
        MAPPER
            .readTree(response.getContentAsByteArray())
            .at("/errors/0/source/parameter")
            .asString());
    assertEquals(0, controller.mutationCalls);
    mvc.perform(post("/mutation/empty").queryParam("fields[articles]", "title"))
        .andExpect(status().isOk())
        .andExpect(content().string("{\"data\":[]}"));
    assertEquals(1, controller.mutationCalls);
  }

  @Test
  void ordinaryHandlersKeepTheirOwnBodyHandling() throws Exception {
    var response =
        mvc.perform(
                patch("/ordinary")
                    .contentType(JSON_API)
                    .content(
                        """
                        {"id":"42","title":"ordinary DTO"}
                        """))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    var body = MAPPER.readTree(response.getContentAsByteArray());
    assertEquals("ordinary DTO", body.path("title").asString());
    assertFalse(body.has("data"));

    var invalid =
        mvc.perform(patch("/ordinary").contentType(JSON_API).content("{\"title\":\" \"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertInstanceOf(MethodArgumentNotValidException.class, invalid.getResolvedException());
    assertNotEquals(JSON_API, invalid.getResponse().getContentType());
    assertTrue(invalid.getResponse().getContentAsString().isEmpty());
  }

  private static void assertValidation(ResultActions result, String code, Set<String> pointers)
      throws Exception {
    var response =
        result
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(JSON_API))
            .andExpect(header().string("Vary", "Accept"))
            .andReturn()
            .getResponse();
    assertFalse(response.getContentAsString().contains("private"));
    JsonNode errors = MAPPER.readTree(response.getContentAsByteArray()).path("errors");
    assertEquals(pointers.size(), errors.size());
    for (JsonNode error : errors) {
      assertFalse(error.has("status"));
      assertEquals(code, error.path("code").asString());
      assertEquals(
          code.equals("INVALID_FIELD") ? "Invalid field value" : "Invalid resource",
          error.path("title").asString());
      assertFalse(error.has("detail"));
    }
    assertEquals(
        pointers,
        StreamSupport.stream(errors.spliterator(), false)
            .map(error -> error.at("/source/pointer").asString())
            .collect(Collectors.toSet()));
  }

  private void assertError(String path, String json, int status, String code) throws Exception {
    var response =
        mvc.perform(patch(path).contentType(JSON_API).content(json))
            .andExpect(status().is(status))
            .andExpect(content().contentType(JSON_API))
            .andReturn()
            .getResponse();
    var error = MAPPER.readTree(response.getContentAsByteArray()).at("/errors/0");
    assertEquals(code, error.path("code").asString());
    assertFalse(error.has("detail"));
    assertFalse(response.getContentAsString().contains("private"));
  }

  @RestController
  @JsonApiEndpoint
  static class ValidationController {
    private @Nullable OrdinaryPatch ordinary;
    private @Nullable MixedPatch mixed;
    private @Nullable CustomPatch custom;
    private @Nullable TypedCreate lastTypedCreate;
    private @Nullable TypedPatch lastTypedPatch;
    final Titles titles = new Titles();
    int mutationCalls;

    @PatchMapping("/ordinary/articles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateOrdinary(@Valid @RequestBody OrdinaryPatch input) {
      ordinary = input;
    }

    @PatchMapping("/mixed/articles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateMixed(@Valid @RequestBody MixedPatch input) {
      mixed = input;
    }

    @PatchMapping("/custom/articles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateCustom(@Valid @RequestBody CustomPatch input) {
      custom = input;
    }

    @PostMapping("/mutation/empty")
    List<MutationArticle> empty() {
      mutationCalls++;
      return List.of();
    }

    @PatchMapping("/mutation/articles/{id}")
    ResponseEntity<JsonApiResponse<List<MutationArticle>>> mutate(
        @Valid @RequestBody ArticlePatch input) {
      mutationCalls++;
      String title = titles.save(input.id(), input.title());
      return ResponseEntity.ok(
          JsonApiResponse.of(
              List.of(
                  new MutationArticle(
                      input.id(), title, new ArticleController.Person("7", "Ada")))));
    }

    @PostMapping("/validation/articles")
    void create(@Valid @RequestBody ArticleCreate input) {
      fail("Invalid create input must not reach the controller");
    }

    @PatchMapping("/validation/articles/{id}")
    void update(@Valid @RequestBody ValidatedPatch input) {
      fail("Invalid PATCH input must not reach the controller");
    }

    @PostMapping("/typed/articles")
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    @ResponseStatus(HttpStatus.CREATED)
    void createTyped(@Valid @RequestBody TypedCreate input) {
      lastTypedCreate = input;
    }

    @PatchMapping("/typed/articles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateTyped(@Valid @RequestBody TypedPatch input) {
      lastTypedPatch = input;
    }
  }

  @JsonApiResource(type = "articles")
  record OrdinaryPatch(
      @JsonApiId String id,
      @JsonApiAttribute @Nullable Boolean featured,
      @JsonApiAttribute @Min(0) @Nullable Integer priority,
      @JsonApiAttribute @Nullable Byline byline) {}

  record Byline(String name, @Nullable String credit) {}

  @JsonApiResource(type = "articles")
  record MixedPatch(
      @JsonApiId String id,
      @JsonApiAttribute PatchPresence<String> title,
      @JsonApiAttribute @Nullable Layout layout) {}

  record Layout(
      @JsonProperty("page~/count") @Nullable Integer pages, PatchPresence<String> caption) {}

  @JsonApiPatchPresence
  record Field<T>(
      @JsonApiPatchPresence.Flag boolean supplied, @JsonApiPatchPresence.Value @Nullable T value) {}

  @JsonApiResource(type = "articles")
  record CustomPatch(
      @JsonApiId String id,
      @JsonApiAttribute @Nullable Boolean featured,
      @JsonApiAttribute PatchPresence<String> title,
      @JsonApiAttribute Field<String> credit,
      @JsonApiAttribute Field<String> caption,
      @JsonApiAttribute Field<Integer> priority) {}

  @JsonApiResource(type = "articles")
  public record MutationArticle(
      @JsonApiId String id,
      @JsonApiAttribute String title,
      @JsonApiRelationship ArticleController.Person author) {}

  static class Titles {
    final Map<String, String> values = new HashMap<>(Map.of("42", "Original"));
    int calls;

    String save(String id, PatchPresence<String> change) {
      calls++;
      if (change instanceof PatchPresence.Present<String>(var title)) {
        values.put(id, title);
      }
      return Objects.requireNonNull(values.get(id));
    }
  }

  @JsonApiResource(type = "people")
  public record Person(@JsonApiId UUID id, @JsonApiAttribute String name) {}

  @JsonApiResource(type = "articles")
  public record TypedCreate(
      @JsonApiRelationship @PermittedReference ById<Person, UUID> author,
      @JsonApiRelationship List<@PermittedReference ResourceReference<Person, UUID>> reviewers,
      @JsonApiRelationship
          @Nullable RelationshipLinkage<ResourceReference<Person, UUID>, EditorMeta> editor) {}

  public record EditorMeta(int rank) {}

  @JsonApiResource(type = "articles")
  record TypedPatch(
      @JsonApiId String id,
      @JsonApiRelationship PatchPresence<@PermittedReference ById<Person, UUID>> author,
      @JsonApiRelationship PatchPresence<List<ResourceReference<Person, UUID>>> reviewers) {}

  @Target({ElementType.FIELD, ElementType.TYPE_USE})
  @Retention(RetentionPolicy.RUNTIME)
  @Constraint(validatedBy = PermittedReferenceValidator.class)
  @SuppressWarnings("unused") // Constraint members are read by Jakarta Validation.
  @interface PermittedReference {
    String message() default "private reference policy";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
  }

  public static class PermittedReferenceValidator
      implements ConstraintValidator<PermittedReference, ResourceReference<?, ?>> {
    @Override
    public boolean isValid(
        @Nullable ResourceReference<?, ?> reference, ConstraintValidatorContext context) {
      if (!ResourceReference.ofId(RESERVED_ID).equals(reference)) {
        return true;
      }
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
          .addPropertyNode("id")
          .addConstraintViolation();
      return false;
    }
  }

  @JsonApiResource(type = "articles")
  record ArticleCreate(
      @JsonApiId @Nullable String id,
      @JsonApiAttribute @JsonProperty("manuscript") Optional<@Valid Section> section) {}

  @HasChange
  @JsonApiResource(type = "articles")
  record ValidatedPatch(
      @JsonApiId String id,
      @JsonApiAttribute PatchPresence<@Valid Section> section,
      @JsonApiRelationship PatchPresence<@NotNull ResourceIdentifier> editor) {}

  record Section(@NotNull List<@Valid Entry> entries) {}

  record Entry(
      @JsonProperty("wire~/value") @NotBlank(message = "private validation message")
          String value) {}

  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @Constraint(validatedBy = HasChangeValidator.class)
  @interface HasChange {
    String message() default "private object policy";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
  }

  public static class HasChangeValidator implements ConstraintValidator<HasChange, ValidatedPatch> {
    @Override
    public boolean isValid(ValidatedPatch patch, ConstraintValidatorContext context) {
      return !patch.section().isOmitted() || !patch.editor().isOmitted();
    }
  }
}
