package com.kazforge.jsonapi.example;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.kazforge.jsonapi.annotation.JsonApiAttribute;
import com.kazforge.jsonapi.annotation.JsonApiId;
import com.kazforge.jsonapi.annotation.JsonApiResource;
import com.kazforge.jsonapi.patch.PatchPresence;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Typed PATCH binding for members that only exist on the deserialization side. */
class InputOnlyPatchIntegrationTest {
  private static final String JSON_API = "application/vnd.api+json";
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private AnnotationConfigWebApplicationContext context;
  private Controller controller;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(ConsumerConfiguration.class, Controller.class);
    context.refresh();
    controller = context.getBean(Controller.class);
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @AfterEach
  void close() {
    context.close();
  }

  private ResultActions patchAttributes(String attributes) throws Exception {
    return mvc.perform(
        patch("/input-only/articles/42")
            .contentType(JSON_API)
            .content(
                """
                {"data":{"type":"articles","id":"42","attributes":%s}}
                """
                    .formatted(attributes)));
  }

  @Test
  void omissionLeavesEveryInputOnlyMemberUnbound() throws Exception {
    patchAttributes("{}").andExpect(status().isNoContent());
    var bound = Objects.requireNonNull(controller.last);
    assertEquals("42", bound.id());
    assertNull(bound.creatorOnly());
    assertNull(bound.setterOnly());
    assertNull(bound.writeOnly());
    assertTrue(bound.setterWrapped().isOmitted());
    assertTrue(bound.writeOnlyWrapped().isOmitted());
  }

  @Test
  void suppliedValuesBindThroughCreatorSetterAndWriteOnlyMembers() throws Exception {
    patchAttributes(
            """
            {"creator-only":"Ada","setter-only":"Grace","write-only":"Alan",
             "setter-wrapped":"Hopper","write-only-wrapped":"Turing"}
            """)
        .andExpect(status().isNoContent());
    var bound = Objects.requireNonNull(controller.last);
    assertEquals("Ada", bound.creatorOnly());
    assertEquals("Grace", bound.setterOnly());
    assertEquals("Alan", bound.writeOnly());
    assertEquals(PatchPresence.present("Hopper"), bound.setterWrapped());
    assertEquals(PatchPresence.present("Turing"), bound.writeOnlyWrapped());
  }

  @Test
  void wrappedInputOnlyMembersDistinguishExplicitNullFromOmission() throws Exception {
    patchAttributes("{\"setter-wrapped\":null}").andExpect(status().isNoContent());
    var bound = Objects.requireNonNull(controller.last);
    assertEquals(PatchPresence.present(null), bound.setterWrapped());
    assertTrue(bound.writeOnlyWrapped().isOmitted());
  }

  @ParameterizedTest
  @ValueSource(strings = {"creator-only", "setter-only", "write-only"})
  void plainInputOnlyMembersRejectExplicitNullAtTheirOwnPointer(String name) throws Exception {
    var response =
        patchAttributes("{\"" + name + "\":null}")
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(JSON_API))
            .andReturn()
            .getResponse();
    var error = MAPPER.readTree(response.getContentAsByteArray()).at("/errors/0");
    assertEquals("UNSUPPORTED_ATTRIBUTE_VALUE", error.path("code").asString());
    assertEquals("/data/attributes/" + name, error.at("/source/pointer").asString());
    assertFalse(error.has("detail"));
    assertNull(controller.last);
  }

  @Test
  void validationReportsInputOnlyMembersAtTheirWirePointer() throws Exception {
    var response =
        patchAttributes("{\"write-only-wrapped\":\" \"}")
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(JSON_API))
            .andReturn()
            .getResponse();
    JsonNode errors = MAPPER.readTree(response.getContentAsByteArray()).path("errors");
    assertEquals(1, errors.size());
    assertEquals("INVALID_FIELD", errors.at("/0/code").asString());
    assertEquals("/data/attributes/write-only-wrapped", errors.at("/0/source/pointer").asString());
    assertFalse(errors.at("/0").has("detail"));
    assertNull(controller.last);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          readOnly | {"readOnly":"Ada"}
          readOnly | {"readOnly":null}
          readOnlyWrapped | {"readOnlyWrapped":"Ada"}
          readOnlyWrapped | {"readOnlyWrapped":null}
          """)
  void suppliedReadOnlyMembersFailAtTheirOwnPointer(String name, String attributes)
      throws Exception {
    var response =
        patchAttributes(attributes)
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(JSON_API))
            .andReturn()
            .getResponse();
    var error = MAPPER.readTree(response.getContentAsByteArray()).at("/errors/0");
    assertEquals("NON_DESERIALIZABLE_PROPERTY", error.path("code").asString());
    assertEquals("/data/attributes/" + name, error.at("/source/pointer").asString());
    assertFalse(error.has("detail"));
    assertNull(controller.last);
  }

  @Test
  void omittingReadOnlyMembersStaysValid() throws Exception {
    patchAttributes("{\"creator-only\":\"Ada\"}").andExpect(status().isNoContent());
    var bound = Objects.requireNonNull(controller.last);
    assertNull(bound.readOnly());
    assertTrue(bound.readOnlyWrapped().isOmitted());
  }

  @RestController
  @JsonApiEndpoint
  static class Controller {
    private @Nullable InputOnlyPatch last;

    @PatchMapping("/input-only/articles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@Valid @RequestBody InputOnlyPatch input) {
      last = input;
    }
  }

  @JsonApiResource(type = "articles")
  static final class InputOnlyPatch {
    private final String id;
    private final @Nullable String creatorOnly;

    private @Nullable String setterOnly;
    private PatchPresence<String> setterWrapped = PatchPresence.omitted();

    @JsonProperty(value = "write-only", access = JsonProperty.Access.WRITE_ONLY)
    @JsonApiAttribute
    private @Nullable String writeOnly;

    @JsonProperty(value = "write-only-wrapped", access = JsonProperty.Access.WRITE_ONLY)
    @JsonApiAttribute
    private PatchPresence<@NotBlank String> writeOnlyWrapped = PatchPresence.omitted();

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonApiAttribute
    private @Nullable String readOnly;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonApiAttribute
    private PatchPresence<String> readOnlyWrapped = PatchPresence.omitted();

    @JsonCreator
    InputOnlyPatch(
        @JsonProperty("id") @JsonApiId String id,
        @JsonProperty("creator-only") @JsonApiAttribute @Nullable String creatorOnly) {
      this.id = id;
      this.creatorOnly = creatorOnly;
    }

    @JsonProperty("setter-only")
    @JsonApiAttribute
    void setSetterOnly(@Nullable String value) {
      this.setterOnly = value;
    }

    @JsonProperty("setter-wrapped")
    @JsonApiAttribute
    void setSetterWrapped(PatchPresence<String> value) {
      this.setterWrapped = value;
    }

    String id() {
      return id;
    }

    @Nullable String creatorOnly() {
      return creatorOnly;
    }

    @Nullable String setterOnly() {
      return setterOnly;
    }

    @Nullable String writeOnly() {
      return writeOnly;
    }

    PatchPresence<String> setterWrapped() {
      return setterWrapped;
    }

    PatchPresence<String> writeOnlyWrapped() {
      return writeOnlyWrapped;
    }

    @Nullable String readOnly() {
      return readOnly;
    }

    PatchPresence<String> readOnlyWrapped() {
      return readOnlyWrapped;
    }
  }
}
