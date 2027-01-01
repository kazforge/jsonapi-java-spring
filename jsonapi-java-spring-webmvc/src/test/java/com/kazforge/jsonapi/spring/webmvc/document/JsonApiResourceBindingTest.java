package com.kazforge.jsonapi.spring.webmvc.document;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.kazforge.jsonapi.api.CreateIdPolicy;
import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.api.JsonApiDocuments;
import com.kazforge.jsonapi.api.JsonApiPatches;
import com.kazforge.jsonapi.api.JsonApiResources;
import com.kazforge.jsonapi.api.ResourceWriteOptions;
import com.kazforge.jsonapi.core.model.Attributes;
import com.kazforge.jsonapi.core.model.DocumentData;
import com.kazforge.jsonapi.core.model.JsonApiDocument;
import com.kazforge.jsonapi.core.model.JsonApiObject;
import com.kazforge.jsonapi.core.model.Link;
import com.kazforge.jsonapi.core.model.Links;
import com.kazforge.jsonapi.core.model.Meta;
import com.kazforge.jsonapi.core.model.ResourceObject;
import com.kazforge.jsonapi.core.validation.DocumentUsage;
import com.kazforge.jsonapi.core.validation.EndpointIdentity;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.diagnostic.CodecFailureCategory;
import com.kazforge.jsonapi.diagnostic.JsonApiDocumentReadException;
import com.kazforge.jsonapi.diagnostic.JsonApiMappingException;
import com.kazforge.jsonapi.diagnostic.MappingDiagnostic;
import com.kazforge.jsonapi.diagnostic.MappingLocation;
import com.kazforge.jsonapi.diagnostic.SourceLocation;
import com.kazforge.jsonapi.document.DocumentReadContext;
import com.kazforge.jsonapi.document.PrimaryDataKind;
import com.kazforge.jsonapi.mapping.BindingSource;
import com.kazforge.jsonapi.mapping.BoundResource;
import com.kazforge.jsonapi.patch.PatchCommand;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiProtocolExceptionResolver;
import com.kazforge.jsonapi.spring.webmvc.internal.JsonApiBodyBinding;
import com.kazforge.jsonapi.spring.webmvc.media.JsonApiMediaNegotiationAdvice;
import com.kazforge.jsonapi.spring.webmvc.media.JsonApiMediaNegotiationInterceptor;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContext;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContextArgumentResolver;
import com.kazforge.jsonapi.spring.webmvc.request.JsonApiRequestContextInterceptor;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

class JsonApiResourceBindingTest {
  private static final EndpointIdentity PATCH_IDENTITY = new EndpointIdentity("articles", "42");
  private static final String JSON_API = "application/vnd.api+json";
  private Recording runtime;
  private AnnotationConfigWebApplicationContext context;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(JsonApiTestConfiguration.class);
    context.refresh();
    runtime = context.getBean(Recording.class);
    Controller.lastCreated = null;
    Controller.validations = 0;
    Controller.invalidCalls = 0;
    Controller.bindingResultCalls = 0;
    OrdinaryConverter.readCalls = 0;
    OrdinaryConverter.writeCalls = 0;
    OrdinaryConverter.writtenValues.clear();
    ArrayFallbackConverter.readCalls = 0;
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @AfterEach
  void closeContext() {
    context.close();
  }

  private static String errorCode(JsonApiDocument document) {
    return java.util.Objects.requireNonNull(
        java.util.Objects.requireNonNull(document.errors()).getFirst().code());
  }

  @Test
  void requestCreateUsesCoreStreamOperationAndValidationRunsAfterBinding() throws Exception {
    mvc.perform(post("/resources").contentType("application/vnd.api+json").content("create-body"))
        .andExpect(status().isOk())
        .andExpect(content().contentType("application/vnd.api+json"));
    assertEquals(1, runtime.reads);
    assertEquals(Dto.class, runtime.readType);
    assertEquals("create-body", runtime.readBody);
    assertEquals("create-body", java.util.Objects.requireNonNull(Controller.lastCreated).name());
    assertEquals(1, Controller.validations);

    var invalid =
        mvc.perform(post("/invalid").contentType("application/vnd.api+json").content("invalid"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertFalse(invalid.getResponse().getContentAsString().contains("invalid"));
    var errors = Objects.requireNonNull(runtime.error.errors());
    assertEquals(
        List.of("INVALID_FIELD", "INVALID_RESOURCE"), errors.stream().map(e -> e.code()).toList());
    assertEquals(
        "/data/attributes/display~1name",
        Objects.requireNonNull(errors.getFirst().source()).pointer());
    assertEquals("/data", Objects.requireNonNull(errors.getLast().source()).pointer());
    var failure =
        assertInstanceOf(MethodArgumentNotValidException.class, invalid.getResolvedException());
    assertNull(
        JsonApiBodyBinding.find(invalid.getRequest(), failure.getBindingResult().getTarget()));
    assertEquals(2, runtime.reads);
    assertEquals(0, Controller.invalidCalls);

    mvc.perform(post("/binding-result").contentType("application/vnd.api+json").content("invalid"))
        .andExpect(status().isOk());
    assertEquals(3, runtime.reads);
    assertEquals(1, Controller.bindingResultCalls);

    var bulk =
        mvc.perform(post("/bulk").contentType("application/vnd.api+json").content("[]"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertFalse(bulk.getResponse().getContentAsString().contains("List"));
    assertEquals(3, runtime.reads);

    var bulkArray =
        mvc.perform(post("/bulk-array").contentType("application/vnd.api+json").content("[]"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertFalse(bulkArray.getResponse().getContentAsString().contains("Dto"));
    assertEquals(0, ArrayFallbackConverter.readCalls);
    assertEquals(3, runtime.reads);
  }

  @Test
  void mapsOnlyKnownInputDiagnosticsToSafeClientErrors() throws Exception {
    for (MappingDiagnostic diagnostic :
        List.of(
            MappingDiagnostic.RESOURCE_TYPE_MISMATCH,
            MappingDiagnostic.RELATIONSHIP_CARDINALITY_MISMATCH,
            MappingDiagnostic.IDENTIFIER_CONVERSION_FAILED)) {
      runtime.mappingDiagnostic = diagnostic;
      var response =
          mvc.perform(
                  post("/resources")
                      .contentType("application/vnd.api+json")
                      .content("private input"))
              .andExpect(status().isBadRequest())
              .andReturn();
      assertFalse(response.getResponse().getContentAsString().contains("private"));
      assertEquals(diagnostic.name(), errorCode(runtime.error));
    }

    runtime.mappingDiagnostic = MappingDiagnostic.MISSING_RESOURCE_ANNOTATION;
    var configurationFailure =
        mvc.perform(
                post("/resources").contentType("application/vnd.api+json").content("private input"))
            .andExpect(status().isInternalServerError())
            .andReturn();
    assertFalse(configurationFailure.getResponse().getContentAsString().contains("private"));
    assertEquals("RESOURCE_BINDING_FAILED", errorCode(runtime.error));
  }

  @Test
  void resolvesInheritedGenericRequestTypesAgainstConcreteController() throws Exception {
    mvc.perform(post("/generic").contentType("application/vnd.api+json").content("generic-body"))
        .andExpect(status().isOk());
    assertEquals(1, runtime.reads);
    assertEquals("generic-body", runtime.readBody);
    ParameterizedType delegated = assertInstanceOf(ParameterizedType.class, runtime.readType);
    assertEquals(GenericDto.class, delegated.getRawType());
    assertArrayEquals(new Type[] {String.class}, delegated.getActualTypeArguments());
  }

  @Test
  void rejectingCreatePassesTheResolvedGenericTypeAndPolicyOnce() throws Exception {
    mvc.perform(post("/generic-drafts").contentType(JSON_API).content("generic-body"))
        .andExpect(status().isOk());
    assertEquals(List.of(Type.class), runtime.rejectTargets);
    ParameterizedType delegated = assertInstanceOf(ParameterizedType.class, runtime.readType);
    assertEquals(GenericDto.class, delegated.getRawType());
    assertArrayEquals(new Type[] {String.class}, delegated.getActualTypeArguments());
    assertEquals(1, runtime.reads);
  }

  @Test
  void legacyRuntimeRejectsWithoutCallingItsExistingCreateOperation() throws Exception {
    runtime.unsupportedIdPolicy = true;
    mvc.perform(post("/drafts").contentType(JSON_API).content("private input"))
        .andExpect(status().isInternalServerError());
    assertEquals("RESOURCE_BINDING_FAILED", errorCode(runtime.error));
    assertEquals(List.of(Class.class), runtime.rejectTargets);
    assertEquals(1, runtime.reads);
    assertNull(Controller.lastCreated);

    mvc.perform(post("/resources").contentType(JSON_API).content("allowed"))
        .andExpect(status().isOk());
    assertEquals(2, runtime.reads);
    assertEquals(List.of(Class.class), runtime.rejectTargets);
    assertEquals(new Dto("allowed"), Controller.lastCreated);
  }

  @Test
  void onlyRejectingCreatesTranslateTheTypedRuntimeDiagnostic() throws Exception {
    runtime.mappingDiagnostic = MappingDiagnostic.CLIENT_GENERATED_ID_NOT_ALLOWED;
    mvc.perform(post("/drafts").contentType(JSON_API).content("private input"))
        .andExpect(status().isForbidden());
    var error = Objects.requireNonNull(runtime.error.errors()).getFirst();
    assertEquals("CLIENT_GENERATED_ID_NOT_ALLOWED", error.code());
    assertEquals("/data/id", Objects.requireNonNull(error.source()).pointer());
    assertEquals("Client-generated IDs are not allowed", error.title());
    assertNull(error.detail());
    mvc.perform(post("/resources").contentType(JSON_API).content("private input"))
        .andExpect(status().isInternalServerError());
    assertEquals("RESOURCE_BINDING_FAILED", errorCode(runtime.error));
    assertNull(Controller.lastCreated);
  }

  @Test
  void directReadWithoutMatchedHandlerKeepsOriginalCreateOperation() throws Exception {
    var request = new MockHttpServletRequest("POST", "/drafts");
    new JsonApiRequestContextInterceptor()
        .preHandle(
            request,
            new MockHttpServletResponse(),
            new HandlerMethod(context.getBean(Controller.class), "draft", Dto.class));
    var previous = RequestContextHolder.getRequestAttributes();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    try {
      var converter = new JsonApiResourceHttpMessageConverter(runtime.runtime);
      assertEquals(
          new Dto("input"),
          converter.read(
              Dto.class, new MockHttpInputMessage("input".getBytes(StandardCharsets.UTF_8))));
      assertTrue(runtime.rejectTargets.isEmpty());
    } finally {
      RequestContextHolder.setRequestAttributes(previous);
    }
  }

  @Test
  void patchBindsTheValidatedDocumentOnceAndKeepsTheGenericTarget() throws Exception {
    mvc.perform(patch("/generic").contentType(JSON_API).content("patch-body"))
        .andExpect(status().isOk());
    assertEquals(List.of("read", "bindPatchWithSources"), runtime.patchOperations);
    assertEquals("patch-body", runtime.readBody);
    ParameterizedType delegated = assertInstanceOf(ParameterizedType.class, runtime.readType);
    assertEquals(GenericDto.class, delegated.getRawType());
    assertArrayEquals(new Type[] {String.class}, delegated.getActualTypeArguments());
    assertEquals(new GenericDto<>("resolved-patch"), runtime.writtenValues.getLast());

    runtime.patchOperations.clear();
    mvc.perform(patch("/command").contentType(JSON_API).content("command-body"))
        .andExpect(status().isNoContent());
    assertEquals(List.of("read", "bindCommand"), runtime.patchOperations);
    assertEquals(Dto.class, runtime.readType);
  }

  @ParameterizedTest
  @CsvSource({
    "/generic, /attributes/title, 400",
    "/generic, /attributes/missing, 500",
    "/generic, /attributes/title/child, 500",
    "/generic, /meta/title, 500",
    "/generic, , 500",
    "/command, /attributes/title, 500"
  })
  void onlyTypedPatchFailuresAtTheExactNullAttributeAreClientErrors(
      String route, @Nullable String path, int expectedStatus) throws Exception {
    runtime.patchFailure =
        new JsonApiMappingException(
            MappingDiagnostic.UNSUPPORTED_ATTRIBUTE_VALUE,
            Dto.class,
            path == null ? null : MappingLocation.parse(path),
            "private");
    mvc.perform(patch(route).contentType(JSON_API).content("patch-body"))
        .andExpect(status().is(expectedStatus));
    var error = Objects.requireNonNull(runtime.error.errors()).getFirst();
    if (expectedStatus == 400) {
      assertEquals("UNSUPPORTED_ATTRIBUTE_VALUE", error.code());
      assertEquals("/data/attributes/title", Objects.requireNonNull(error.source()).pointer());
    } else {
      assertEquals("RESOURCE_BINDING_FAILED", error.code());
      assertNull(error.source());
    }
  }

  @ParameterizedTest
  @CsvSource({
    "/generic, NON_DESERIALIZABLE_PROPERTY, /attributes/title, 400",
    "/generic, NON_DESERIALIZABLE_PROPERTY, /relationships/author/data, 400",
    "/generic, NON_DESERIALIZABLE_PROPERTY, /meta, 400",
    "/generic, NON_DESERIALIZABLE_PROPERTY, , 500",
    "/generic, NON_DESERIALIZABLE_PATCH_DECLARATION, /attributes/title, 500",
    "/generic, NON_DESERIALIZABLE_PATCH_DECLARATION, /id, 500",
    "/command, NON_DESERIALIZABLE_PROPERTY, /attributes/title, 500"
  })
  void onlyTypedPatchRejectionsUseTheCoreMemberLocation(
      String route, MappingDiagnostic diagnostic, @Nullable String path, int expectedStatus)
      throws Exception {
    runtime.patchFailure =
        new JsonApiMappingException(
            diagnostic, Dto.class, path == null ? null : MappingLocation.parse(path), "private");
    mvc.perform(patch(route).contentType(JSON_API).content("patch-body"))
        .andExpect(status().is(expectedStatus));
    var error = Objects.requireNonNull(runtime.error.errors()).getFirst();
    if (expectedStatus == 400) {
      assertEquals("NON_DESERIALIZABLE_PROPERTY", error.code());
      assertEquals("/data" + path, Objects.requireNonNull(error.source()).pointer());
    } else {
      assertEquals("RESOURCE_BINDING_FAILED", error.code());
      assertNull(error.source());
    }
  }

  @Test
  void unsupportedSourceAwareOperationsFailClosedWithoutRetry() throws Exception {
    runtime.unsupportedSources = true;
    mvc.perform(post("/resources").contentType(JSON_API).content("create"))
        .andExpect(status().isInternalServerError());
    assertEquals(1, runtime.reads);
    assertEquals("RESOURCE_BINDING_FAILED", errorCode(runtime.error));

    mvc.perform(patch("/generic").contentType(JSON_API).content("patch"))
        .andExpect(status().isInternalServerError());
    assertEquals(List.of("read", "bindPatchWithSources"), runtime.patchOperations);
    assertEquals("RESOURCE_BINDING_FAILED", errorCode(runtime.error));
  }

  @Test
  void onlyTheSameBindingTargetInTheCurrentDispatchGetsSourceAwareErrors() throws Exception {
    var invalid =
        mvc.perform(post("/invalid").contentType(JSON_API).content("invalid"))
            .andExpect(status().isBadRequest())
            .andReturn();
    var failure =
        assertInstanceOf(MethodArgumentNotValidException.class, invalid.getResolvedException());
    var target = assertInstanceOf(Dto.class, failure.getBindingResult().getTarget());
    var request = invalid.getRequest();
    var handler = Objects.requireNonNull(invalid.getHandler());
    var response = new org.springframework.mock.web.MockHttpServletResponse();
    var dispatches = new JsonApiRequestContextInterceptor();
    var resolver = new JsonApiProtocolExceptionResolver(runtime.runtime);
    dispatches.preHandle(request, response, handler);
    var dispatch = JsonApiRequestContext.find(request);

    JsonApiBodyBinding.remember(request, dispatch, new RecordedBinding<>(new Dto(target.name())));
    assertTrue(JsonApiErrorResponse.fromValidation(request, failure).isEmpty());

    JsonApiBodyBinding.remember(request, dispatch, new RecordedBinding<>(target));
    assertTrue(JsonApiErrorResponse.fromValidation(request, failure).isPresent());
    dispatches.preHandle(request, response, handler);
    resolver.resolveException(request, response, handler, failure);
    assertEquals("INVALID_REQUEST", errorCode(runtime.error));
    assertEquals("400", Objects.requireNonNull(runtime.error.errors()).getFirst().status());
  }

  @Test
  void onlyReadTimeIncludeDiagnosticsWithARequestedPathAreQueryErrors() throws Exception {
    for (MappingDiagnostic diagnostic :
        List.of(
            MappingDiagnostic.DENIED_RELATIONSHIP_INCLUDE,
            MappingDiagnostic.INVALID_INCLUDE_PATH,
            MappingDiagnostic.INCLUDE_DEPTH_EXCEEDED)) {
      runtime.writeDiagnostic = diagnostic;
      mvc.perform(get("/one").queryParam("include", "author")).andExpect(status().isBadRequest());
      var error = Objects.requireNonNull(runtime.error.errors()).getFirst();
      assertEquals("DISALLOWED_INCLUDE_PATH", error.code());
      assertEquals("include", Objects.requireNonNull(error.source()).parameter());
    }
    mvc.perform(get("/one")).andExpect(status().isInternalServerError());
    mvc.perform(
            post("/resources")
                .queryParam("include", "author")
                .contentType(JSON_API)
                .content("valid"))
        .andExpect(status().isInternalServerError());
    runtime.writeDiagnostic = MappingDiagnostic.MISSING_RESOURCE_ANNOTATION;
    mvc.perform(get("/one").queryParam("include", "author"))
        .andExpect(status().isInternalServerError());
    assertEquals("RESPONSE_SERIALIZATION_FAILED", errorCode(runtime.error));
  }

  @Test
  void writesSingletonAndCollectionValuesThroughActualMvcConverter() throws Exception {
    mvc.perform(get("/one").accept("application/vnd.api+json").queryParam("include", "author"))
        .andExpect(status().isOk())
        .andExpect(content().string("resource-document"));
    assertEquals("writeOne", runtime.writes.getLast());
    assertEquals(new Dto("one"), runtime.writtenValues.getLast());
    assertTrue(runtime.options.getLast().selection().includeRequested());
    assertNull(runtime.options.getLast().envelope().jsonapi());

    mvc.perform(get("/many").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string("collection-document"));
    assertEquals("writeMany", runtime.writes.getLast());
    assertEquals(List.of(new Dto("many")), runtime.writtenValues.getLast());
    assertFalse(runtime.options.getLast().selection().includeRequested());
    assertNull(runtime.options.getLast().envelope().jsonapi());
    mvc.perform(get("/empty").accept("application/vnd.api+json")).andExpect(status().isOk());
    assertEquals("writeMany", runtime.writes.getLast());
    assertEquals(List.of(), runtime.writtenValues.getLast());
  }

  @Test
  void writesPresentAndAbsentNullableResponsesThroughTheDeclaredType() throws Exception {
    mvc.perform(get("/nullable-present").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string("nullable-document"));
    assertEquals("writeNullableOne", runtime.writes.getLast());
    assertEquals(new Dto("present"), runtime.writtenValues.getLast());
    assertEquals(Dto.class, runtime.nullableTypes.getLast());
    assertNull(runtime.options.getLast().envelope().jsonapi());

    mvc.perform(get("/nullable-absent").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string("nullable-document"));
    assertEquals("writeNullableOne", runtime.writes.getLast());
    assertNull(runtime.writtenValues.getLast());
    assertEquals(Dto.class, runtime.nullableTypes.getLast());
  }

  @Test
  void nullableResponsesKeepEnvelopeAndRepresentationSelection() throws Exception {
    mvc.perform(
            get("/nullable-envelope")
                .accept("application/vnd.api+json")
                .queryParam("include", "author")
                .queryParam("fields[articles]", "title"))
        .andExpect(status().isOk());
    ResourceWriteOptions options = runtime.options.getLast();
    assertEquals(
        "8", java.util.Objects.requireNonNull(options.envelope().meta()).members().get("page"));
    assertTrue(
        java.util.Objects.requireNonNull(options.envelope().links()).links().containsKey("self"));
    assertEquals(JsonApiObject.ofVersion("1.1"), options.envelope().jsonapi());
    assertTrue(options.selection().includeRequested());
    assertEquals("author", options.selection().includePaths().getFirst().dotted());
    assertEquals(List.of("title"), options.selection().fieldsets().get("articles"));
  }

  @Test
  void nullableResponseEntitiesPreserveStatusAndHeaders() throws Exception {
    mvc.perform(get("/nullable-entity").accept("application/vnd.api+json"))
        .andExpect(status().isAccepted())
        .andExpect(header().string("X-Nullable", "kept"))
        .andExpect(content().contentType("application/vnd.api+json"));
    assertEquals("writeNullableOne", runtime.writes.getLast());
    assertNull(runtime.writtenValues.getLast());
    assertEquals(Dto.class, runtime.nullableTypes.getLast());
  }

  @Test
  void nullableResponsesPreserveResolvedGenericControllerTypes() throws Exception {
    mvc.perform(get("/generic-nullable").accept("application/vnd.api+json"))
        .andExpect(status().isOk());
    ParameterizedType presentType =
        assertInstanceOf(ParameterizedType.class, runtime.nullableTypes.getLast());
    assertEquals(GenericDto.class, presentType.getRawType());
    assertArrayEquals(new Type[] {String.class}, presentType.getActualTypeArguments());
    assertEquals(new GenericDto<>("resolved"), runtime.writtenValues.getLast());

    mvc.perform(get("/generic-nullable-absent").accept("application/vnd.api+json"))
        .andExpect(status().isOk());
    assertNull(runtime.writtenValues.getLast());
    ParameterizedType absentType =
        assertInstanceOf(ParameterizedType.class, runtime.nullableTypes.getLast());
    assertEquals(GenericDto.class, absentType.getRawType());
    assertArrayEquals(new Type[] {String.class}, absentType.getActualTypeArguments());

    mvc.perform(get("/generic-nullable-entity").accept("application/vnd.api+json"))
        .andExpect(status().isCreated());
    assertEquals(new GenericDto<>("resolved"), runtime.writtenValues.getLast());
    ParameterizedType entityType =
        assertInstanceOf(ParameterizedType.class, runtime.nullableTypes.getLast());
    assertEquals(GenericDto.class, entityType.getRawType());
    assertArrayEquals(new Type[] {String.class}, entityType.getActualTypeArguments());
  }

  @Test
  void nullableResponsesUseTheDeclaredTypeRatherThanTheRuntimeSubtype() throws Exception {
    mvc.perform(get("/nullable-subtype").accept("application/vnd.api+json"))
        .andExpect(status().isOk());
    assertEquals(BaseResource.class, runtime.nullableTypes.getLast());
    assertInstanceOf(SpecializedResource.class, runtime.writtenValues.getLast());
  }

  @Test
  void rejectsUnsupportedNullableDeclarationsWithoutRuntimeFallback() throws Exception {
    int writes = runtime.writes.size();
    for (String path :
        List.of(
            "/nullable-raw",
            "/nullable-list",
            "/nullable-array",
            "/nullable-object",
            "/nullable-wildcard",
            "/nullable-nested-wildcard-array")) {
      var response =
          mvc.perform(get(path).accept("application/vnd.api+json"))
              .andExpect(status().isInternalServerError())
              .andReturn();
      assertEquals("RESPONSE_SERIALIZATION_FAILED", errorCode(runtime.error));
      assertFalse(response.getResponse().getContentAsString().contains("private"));
    }
    assertEquals(writes, runtime.writes.size());
    assertTrue(runtime.nullableTypes.isEmpty());
  }

  @Test
  void unsupportedNullableRuntimeFailsThroughTheSafeSerializationError() throws Exception {
    runtime.unsupportedNullable = true;
    var response =
        mvc.perform(get("/nullable-present").accept("application/vnd.api+json"))
            .andExpect(status().isInternalServerError())
            .andReturn();
    assertEquals("RESPONSE_SERIALIZATION_FAILED", errorCode(runtime.error));
    assertFalse(response.getResponse().getContentAsString().contains("private"));
  }

  @Test
  void nullableReadsUseTheExistingIncludePolicyAndDiagnosticsForAbsentResources() throws Exception {
    runtime.writeDiagnostic = MappingDiagnostic.DENIED_RELATIONSHIP_INCLUDE;
    mvc.perform(
            get("/nullable-absent")
                .accept("application/vnd.api+json")
                .queryParam("include", "author"))
        .andExpect(status().isBadRequest());
    assertEquals(
        "DISALLOWED_INCLUDE_PATH",
        java.util.Objects.requireNonNull(runtime.error.errors()).getFirst().code());
    mvc.perform(get("/nullable-absent").accept("application/vnd.api+json"))
        .andExpect(status().isInternalServerError());
    assertEquals("RESPONSE_SERIALIZATION_FAILED", errorCode(runtime.error));
  }

  @Test
  void plainNullAndNoContentResponsesRemainBodyless() throws Exception {
    mvc.perform(get("/bodyless").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string(""));
    mvc.perform(get("/no-content").accept("application/vnd.api+json"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    assertTrue(runtime.writes.isEmpty());
  }

  @Test
  void rawStringAndByteResponsesBypassResourceSerialization() throws Exception {
    int resourceWrites = runtime.writes.size();
    mvc.perform(get("/plain-string").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string("plain"));
    mvc.perform(get("/raw-bytes").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().bytes("bytes".getBytes(StandardCharsets.UTF_8)));
    assertEquals(resourceWrites, runtime.writes.size());
  }

  @Test
  void responseEntitiesPreserveHeadersAndUnwrapResourceEnvelopes() throws Exception {
    mvc.perform(get("/entity").accept("application/vnd.api+json"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/resources/7"))
        .andExpect(header().string("X-Trace", "kept"))
        .andExpect(header().string("Vary", "Accept"))
        .andExpect(content().contentType("application/vnd.api+json"));

    mvc.perform(get("/entity-list").accept("application/vnd.api+json"))
        .andExpect(status().isAccepted())
        .andExpect(header().string("X-Trace", "list"));
    assertEquals("writeMany", runtime.writes.getLast());

    mvc.perform(get("/wrapped-entity").accept("application/vnd.api+json"))
        .andExpect(status().isAccepted());
    assertEquals("writeOne", runtime.writes.getLast());
    assertEquals(new Dto("wrapped"), runtime.writtenValues.getLast());
    assertEquals(
        "entity",
        java.util.Objects.requireNonNull(runtime.options.getLast().envelope().meta())
            .members()
            .get("source"));
    assertEquals(JsonApiObject.ofVersion("1.1"), runtime.options.getLast().envelope().jsonapi());
  }

  @Test
  void paginationEnvelopeLeavesRuntimeDefaultsIntact() throws Exception {
    mvc.perform(get("/page").accept("application/vnd.api+json")).andExpect(status().isOk());
    assertEquals(
        "7",
        java.util.Objects.requireNonNull(runtime.options.getLast().envelope().meta())
            .members()
            .get("page"));
    Links pageLinks =
        java.util.Objects.requireNonNull(runtime.options.getLast().envelope().links());
    assertTrue(pageLinks.links().containsKey("self"));
    assertTrue(pageLinks.links().containsKey("next"));
    assertNull(runtime.options.getLast().envelope().jsonapi());
  }

  @Test
  void resourceWritesResetUncommittedOutputAndSkipCommittedResponses() throws Exception {
    mvc.perform(get("/writer-selected").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string("resource-document"))
        .andExpect(content().contentType("application/vnd.api+json"))
        .andExpect(header().string("X-Pending", "preserved"));
    assertEquals(new Dto("writer-selected"), runtime.writtenValues.getLast());
    int writesBeforeCommitted = runtime.writes.size();
    mvc.perform(get("/committed").accept("application/vnd.api+json"))
        .andExpect(status().isOk())
        .andExpect(content().string("already-written"));
    assertEquals(writesBeforeCommitted, runtime.writes.size());
  }

  @Test
  void asyncRedispatchAndOrdinarySameDtoRequestsDoNotLeakContext() throws Exception {
    var pending =
        mvc.perform(
                get("/async")
                    .accept("application/vnd.api+json")
                    .queryParam("include", "author")
                    .queryParam("fields[articles]", "title"))
            .andReturn();
    assertTrue(pending.getRequest().isAsyncStarted());
    pending.getAsyncResult();
    mvc.perform(asyncDispatch(pending)).andExpect(status().isOk());
    assertEquals("writeOne", runtime.writes.getLast());
    assertTrue(runtime.options.getLast().selection().includeRequested());
    assertEquals(
        "author", runtime.options.getLast().selection().includePaths().getFirst().dotted());
    assertEquals(
        List.of("title"), runtime.options.getLast().selection().fieldsets().get("articles"));

    mvc.perform(get("/one").accept("application/vnd.api+json")).andExpect(status().isOk());
    assertFalse(runtime.options.getLast().selection().includeRequested());
    assertTrue(runtime.options.getLast().selection().includePaths().isEmpty());
    assertTrue(runtime.options.getLast().selection().fieldsets().isEmpty());

    int resourceReads = runtime.reads;
    int resourceWrites = runtime.writes.size();
    for (String contentType : List.of("application/json", "application/vnd.api+json")) {
      for (String accept : List.of("application/json", "*/*", "application/vnd.api+json")) {
        mvc.perform(post("/ordinary").contentType(contentType).accept(accept).content("ordinary"))
            .andExpect(status().isOk())
            .andExpect(content().string("ordinary"))
            .andExpect(
                content()
                    .contentType(
                        accept.equals("application/vnd.api+json")
                            ? "application/vnd.api+json"
                            : "application/json"));
      }
    }
    assertEquals(6, OrdinaryConverter.readCalls);
    assertEquals(6, OrdinaryConverter.writeCalls);
    assertEquals(
        List.of("ordinary", "ordinary", "ordinary", "ordinary", "ordinary", "ordinary"),
        List.copyOf(OrdinaryConverter.writtenValues));
    assertEquals(resourceReads, runtime.reads);
    assertEquals(resourceWrites, runtime.writes.size());

    int relationshipReads = OrdinaryConverter.readCalls;
    mvc.perform(
            post("/relationship")
                .contentType("application/vnd.api+json")
                .accept("application/vnd.api+json")
                .content("relationship"))
        .andExpect(status().isOk())
        .andExpect(content().string("relationship"))
        .andExpect(content().contentType("application/vnd.api+json"));
    assertEquals(relationshipReads + 1, OrdinaryConverter.readCalls);
    assertEquals(resourceReads, runtime.reads);
    assertEquals(resourceWrites, runtime.writes.size());

    mvc.perform(post("/resources").contentType("application/vnd.api+json").content("next"))
        .andExpect(status().isOk());
    assertEquals(resourceReads + 1, runtime.reads);
  }

  @Test
  void documentReadAndResourceSerializationFailuresAreSafe() throws Exception {
    runtime.failRead = true;
    var invalid =
        mvc.perform(post("/resources").contentType("application/vnd.api+json").content("secret"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertFalse(invalid.getResponse().getContentAsString().contains("secret"));
    assertEquals(
        "MALFORMED_JSON",
        java.util.Objects.requireNonNull(runtime.error.errors()).getFirst().code());

    runtime.failWrite = true;
    var failed = mvc.perform(get("/one").accept("application/vnd.api+json")).andReturn();
    assertEquals(500, failed.getResponse().getStatus());
    assertEquals("application/vnd.api+json", failed.getResponse().getContentType());
    assertFalse(failed.getResponse().getContentAsString().contains("secret"));
    assertEquals(
        "RESPONSE_SERIALIZATION_FAILED",
        java.util.Objects.requireNonNull(runtime.error.errors()).getFirst().code());
  }

  @Configuration(proxyBeanMethods = false)
  @EnableWebMvc
  static class JsonApiTestConfiguration implements WebMvcConfigurer {
    @org.springframework.beans.factory.annotation.Autowired Recording recording;

    @Bean
    Recording recording() {
      return new Recording();
    }

    @Bean
    JsonApi runtime(Recording recording) {
      return recording.runtime;
    }

    @Bean
    Controller controller() {
      return new Controller();
    }

    @Bean
    OrdinaryController ordinaryController() {
      return new OrdinaryController();
    }

    @Bean
    ConcreteGenericController genericController() {
      return new ConcreteGenericController();
    }

    @Bean
    JsonApiMediaNegotiationAdvice advice() {
      return new JsonApiMediaNegotiationAdvice();
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
      builder.addCustomConverter(
          new JsonApiResourceHttpMessageConverter(recording.runtime, request -> PATCH_IDENTITY));
      builder.addCustomConverter(new OrdinaryConverter());
      builder.addCustomConverter(new ArrayFallbackConverter());
    }

    @Override
    public void addInterceptors(
        org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
      registry.addInterceptor(new JsonApiMediaNegotiationInterceptor());
      registry.addInterceptor(new JsonApiRequestContextInterceptor());
    }

    @Override
    public void addArgumentResolvers(
        List<org.springframework.web.method.support.HandlerMethodArgumentResolver> resolvers) {
      resolvers.add(new JsonApiRequestContextArgumentResolver());
    }

    @Override
    public Validator getValidator() {
      return new DtoValidator();
    }

    @Override
    public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
      resolvers.addFirst(new JsonApiProtocolExceptionResolver(recording.runtime));
    }
  }

  @JsonApiEndpoint
  @RestController
  static class Controller {
    static @Nullable Dto lastCreated;
    static int validations;
    static int invalidCalls;
    static int bindingResultCalls;

    @PostMapping("/resources")
    Dto create(@RequestBody @Validated Dto dto) {
      validations++;
      lastCreated = dto;
      return dto;
    }

    @PostMapping("/drafts")
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    public Dto draft(@RequestBody Dto dto) {
      lastCreated = dto;
      return dto;
    }

    @PostMapping("/invalid")
    Dto invalid(@RequestBody @Validated Dto dto) {
      invalidCalls++;
      return dto;
    }

    @PostMapping("/binding-result")
    Dto bindingResult(@RequestBody @Validated Dto dto, BindingResult errors) {
      if (errors.hasErrors()) {
        bindingResultCalls++;
      }
      return dto;
    }

    @PostMapping("/bulk")
    void bulk(@RequestBody List<Dto> dto) {
      assertNotNull(dto);
    }

    @PostMapping("/bulk-array")
    void bulkArray(@RequestBody Dto[] dto) {
      assertNotNull(dto);
    }

    @PostMapping("/relationship")
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    Dto relationship(@RequestBody Dto dto) {
      return dto;
    }

    @PatchMapping("/command")
    ResponseEntity<Void> command(@RequestBody PatchCommand<Dto> command) {
      assertEquals("42", command.identity());
      return ResponseEntity.noContent().build();
    }

    @GetMapping("/one")
    Dto one() {
      return new Dto("one");
    }

    @GetMapping("/many")
    List<Dto> many() {
      return List.of(new Dto("many"));
    }

    @GetMapping("/empty")
    List<Dto> empty() {
      return List.of();
    }

    @GetMapping("/nullable-present")
    JsonApiNullableResponse<Dto> nullablePresent() {
      return JsonApiNullableResponse.of(new Dto("present"));
    }

    @GetMapping("/nullable-absent")
    JsonApiNullableResponse<Dto> nullableAbsent() {
      return JsonApiNullableResponse.of(null);
    }

    @GetMapping("/nullable-envelope")
    JsonApiNullableResponse<Dto> nullableEnvelope() {
      return JsonApiNullableResponse.of(new Dto("envelope"))
          .withMeta(Meta.of(Map.of("page", "8")))
          .withLinks(Links.ofLinks(Map.of("self", Link.ObjectLink.ofHref("/articles?page=2"))))
          .withJsonApi(JsonApiObject.ofVersion("1.1"));
    }

    @GetMapping("/nullable-entity")
    ResponseEntity<JsonApiNullableResponse<Dto>> nullableEntity() {
      return ResponseEntity.accepted()
          .header("X-Nullable", "kept")
          .body(JsonApiNullableResponse.of(null));
    }

    @GetMapping("/nullable-subtype")
    JsonApiNullableResponse<BaseResource> nullableSubtype() {
      return JsonApiNullableResponse.of(new SpecializedResource());
    }

    @GetMapping("/nullable-raw")
    @SuppressWarnings("rawtypes")
    JsonApiNullableResponse nullableRaw() {
      return JsonApiNullableResponse.of(new Dto("raw"));
    }

    @GetMapping("/nullable-list")
    JsonApiNullableResponse<List<Dto>> nullableList() {
      return JsonApiNullableResponse.of(List.of(new Dto("list")));
    }

    @GetMapping("/nullable-array")
    JsonApiNullableResponse<Dto[]> nullableArray() {
      return JsonApiNullableResponse.of(new Dto[] {new Dto("array")});
    }

    @GetMapping("/nullable-object")
    JsonApiNullableResponse<Object> nullableObject() {
      return JsonApiNullableResponse.of(new Dto("object"));
    }

    @GetMapping("/nullable-wildcard")
    JsonApiNullableResponse<? extends Dto> nullableWildcard() {
      return JsonApiNullableResponse.of(new Dto("wildcard"));
    }

    @GetMapping("/nullable-nested-wildcard-array")
    JsonApiNullableResponse<GenericDto<List<? extends Dto>[]>> nullableNestedWildcardArray() {
      return JsonApiNullableResponse.of(null);
    }

    @GetMapping("/bodyless")
    @Nullable Dto bodyless() {
      return null;
    }

    @GetMapping("/no-content")
    ResponseEntity<Void> noContent() {
      return ResponseEntity.noContent().build();
    }

    @GetMapping("/plain-string")
    String plainString() {
      return "plain";
    }

    @GetMapping("/raw-bytes")
    byte[] rawBytes() {
      return "bytes".getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/entity")
    ResponseEntity<Dto> entity() {
      return ResponseEntity.status(HttpStatus.CREATED)
          .contentType(MediaType.parseMediaType("application/json;charset=UTF-16"))
          .location(java.net.URI.create("/resources/7"))
          .header("X-Trace", "kept")
          .body(new Dto("entity"));
    }

    @GetMapping("/page")
    JsonApiResponse<List<Dto>> page() {
      return JsonApiResponse.of(List.of(new Dto("page")))
          .withMeta(Meta.of(java.util.Map.of("page", "7")))
          .withLinks(
              Links.ofLinks(
                  Map.of(
                      "self", Link.ObjectLink.ofHref("/articles?page=2"),
                      "next", Link.ObjectLink.ofHref("/articles?page=3"))));
    }

    @GetMapping("/entity-list")
    ResponseEntity<List<Dto>> entityList() {
      return ResponseEntity.accepted()
          .header("X-Trace", "list")
          .body(List.of(new Dto("entity-list")));
    }

    @GetMapping("/wrapped-entity")
    ResponseEntity<JsonApiResponse<Dto>> wrappedEntity() {
      return ResponseEntity.accepted()
          .body(
              JsonApiResponse.of(new Dto("wrapped"))
                  .withMeta(Meta.of(Map.of("source", "entity")))
                  .withJsonApi(JsonApiObject.ofVersion("1.1")));
    }

    @GetMapping("/async")
    Callable<Dto> async() {
      return () -> new Dto("async");
    }

    @GetMapping("/writer-selected")
    Dto writerSelected(HttpServletResponse response) throws java.io.IOException {
      response.setCharacterEncoding("UTF-16");
      response.getWriter().write("discarded");
      response.setHeader("X-Pending", "preserved");
      return new Dto("writer-selected");
    }

    @GetMapping("/committed")
    Dto committed(HttpServletResponse response) throws java.io.IOException {
      response.getOutputStream().write("already-written".getBytes(StandardCharsets.UTF_8));
      response.flushBuffer();
      return new Dto("must-not-serialize");
    }
  }

  abstract static class GenericController<T> {
    abstract T nullableValue();

    @PostMapping("/generic")
    GenericDto<T> create(@RequestBody GenericDto<T> value) {
      return value;
    }

    @PostMapping("/generic-drafts")
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    GenericDto<T> draft(@RequestBody GenericDto<T> value) {
      return value;
    }

    @PatchMapping("/generic")
    GenericDto<T> update(@RequestBody GenericDto<T> value) {
      return value;
    }

    @GetMapping("/generic-nullable")
    JsonApiNullableResponse<GenericDto<T>> nullable() {
      return JsonApiNullableResponse.of(new GenericDto<>(nullableValue()));
    }

    @GetMapping("/generic-nullable-absent")
    JsonApiNullableResponse<GenericDto<T>> nullableAbsent() {
      return JsonApiNullableResponse.of(null);
    }

    @GetMapping("/generic-nullable-entity")
    ResponseEntity<JsonApiNullableResponse<GenericDto<T>>> nullableEntity() {
      return ResponseEntity.status(HttpStatus.CREATED)
          .body(JsonApiNullableResponse.of(new GenericDto<>(nullableValue())));
    }
  }

  @JsonApiEndpoint
  @RestController
  static class ConcreteGenericController extends GenericController<String> {
    @Override
    String nullableValue() {
      return "resolved";
    }
  }

  @RestController
  static class OrdinaryController {
    @PostMapping("/ordinary")
    Dto ordinary(@RequestBody Dto dto) {
      return dto;
    }
  }

  record Dto(String name) {}

  record GenericDto<T>(T value) {}

  static class BaseResource {}

  static final class SpecializedResource extends BaseResource {}

  static class DtoValidator implements Validator {
    @Override
    public boolean supports(Class<?> clazz) {
      return Dto.class.isAssignableFrom(clazz);
    }

    @Override
    public void validate(Object target, Errors errors) {
      if (((Dto) target).name().equals("invalid")) {
        errors.rejectValue("name", "private-code", "private error message");
        errors.reject("invalid", "invalid");
      }
    }
  }

  static class OrdinaryConverter
      extends org.springframework.http.converter.AbstractHttpMessageConverter<Dto> {
    static int readCalls;
    static int writeCalls;
    static final List<String> writtenValues = new ArrayList<>();

    OrdinaryConverter() {
      super(MediaType.APPLICATION_JSON, MediaType.ALL);
    }

    @Override
    protected boolean supports(Class<?> clazz) {
      return Dto.class.isAssignableFrom(clazz);
    }

    @Override
    protected Dto readInternal(Class<? extends Dto> clazz, HttpInputMessage input)
        throws java.io.IOException {
      String name = new String(input.getBody().readAllBytes(), StandardCharsets.UTF_8);
      readCalls++;
      return new Dto(name);
    }

    @Override
    protected void writeInternal(Dto dto, org.springframework.http.HttpOutputMessage output)
        throws java.io.IOException {
      writeCalls++;
      writtenValues.add(dto.name());
      output.getBody().write(dto.name().getBytes(StandardCharsets.UTF_8));
    }
  }

  static class ArrayFallbackConverter
      extends org.springframework.http.converter.AbstractHttpMessageConverter<Dto[]> {
    static int readCalls;

    ArrayFallbackConverter() {
      super(MediaType.APPLICATION_JSON, MediaType.ALL);
    }

    @Override
    protected boolean supports(Class<?> clazz) {
      return Dto[].class.isAssignableFrom(clazz);
    }

    @Override
    protected Dto[] readInternal(Class<? extends Dto[]> clazz, HttpInputMessage input)
        throws java.io.IOException {
      input.getBody().readAllBytes();
      readCalls++;
      return new Dto[0];
    }

    @Override
    protected void writeInternal(Dto[] dtos, org.springframework.http.HttpOutputMessage output)
        throws java.io.IOException {
      output.getBody().write("array".getBytes(StandardCharsets.UTF_8));
    }
  }

  static class Recording {
    final List<String> writes = new ArrayList<>();
    final List<@Nullable Object> writtenValues = new ArrayList<>();
    final List<ResourceWriteOptions> options = new ArrayList<>();
    final List<Type> nullableTypes = new ArrayList<>();
    final List<String> patchOperations = new ArrayList<>();
    final List<Class<?>> rejectTargets = new ArrayList<>();
    int reads;
    boolean failRead;
    boolean failWrite;
    boolean unsupportedSources;
    boolean unsupportedIdPolicy;
    boolean unsupportedNullable;
    @Nullable MappingDiagnostic mappingDiagnostic;
    @Nullable MappingDiagnostic writeDiagnostic;
    JsonApiDocument error =
        JsonApiDocument.withError(com.kazforge.jsonapi.core.model.ErrorObject.ofTitle("initial"));
    @Nullable Type readType;
    String readBody = "";
    final JsonApiResources resources;
    final JsonApiDocuments documents;
    final JsonApiPatches patches;
    final JsonApi runtime;
    @Nullable JsonApiMappingException patchFailure;
    final JsonApiDocument patchDocument =
        JsonApiDocument.withData(
            new DocumentData.SingleResource(
                ResourceObject.of("articles", "42")
                    .withAttributes(
                        Attributes.ofAttributes(Collections.singletonMap("title", null)))));

    Recording() {
      resources =
          (JsonApiResources)
              Proxy.newProxyInstance(
                  JsonApiResources.class.getClassLoader(),
                  new Class<?>[] {JsonApiResources.class},
                  (proxy, method, args) ->
                      switch (method.getName()) {
                        case "readCreateWithSources" -> {
                          reads++;
                          if (method.getParameterCount() == 3) {
                            assertEquals(CreateIdPolicy.REJECT, args[2]);
                            rejectTargets.add(method.getParameterTypes()[1]);
                            if (unsupportedIdPolicy) {
                              yield InvocationHandler.invokeDefault(proxy, method, args);
                            }
                          }
                          if (unsupportedSources) {
                            throw new UnsupportedOperationException(
                                "Unsupported source-aware read");
                          }
                          if (mappingDiagnostic != null) {
                            throw new JsonApiMappingException(
                                mappingDiagnostic, Dto.class, null, "private mapping details");
                          }
                          if (failRead) {
                            throw new JsonApiDocumentReadException(
                                CodecFailureCategory.MALFORMED_JSON,
                                "",
                                SourceLocation.UNKNOWN,
                                "secret");
                          }
                          Object target = args[1];
                          readType = (Type) target;
                          readBody =
                              new String(
                                  ((InputStream) args[0]).readAllBytes(), StandardCharsets.UTF_8);
                          if (target instanceof ParameterizedType parameterized
                              && parameterized.getRawType() == GenericDto.class) {
                            yield new RecordedBinding<>(new GenericDto<>("resolved-generic"));
                          }
                          yield new RecordedBinding<>(new Dto(readBody));
                        }
                        case "writeOne", "writeMany" -> {
                          if (writeDiagnostic != null) {
                            throw JsonApiMappingException.withoutLocation(
                                writeDiagnostic, Dto.class, "private write details");
                          }
                          writes.add(method.getName());
                          if (failWrite) {
                            throw new IllegalStateException("secret");
                          }
                          writtenValues.add(args[0]);
                          ResourceWriteOptions opts = (ResourceWriteOptions) args[1];
                          options.add(opts);
                          ((ByteArrayOutputStream) args[2])
                              .write(
                                  (method.getName().equals("writeOne")
                                          ? "resource-document"
                                          : "collection-document")
                                      .getBytes(StandardCharsets.UTF_8));
                          yield null;
                        }
                        case "writeNullableOne" -> {
                          if (unsupportedNullable) {
                            throw new UnsupportedOperationException("private nullable details");
                          }
                          if (writeDiagnostic != null) {
                            throw JsonApiMappingException.withoutLocation(
                                writeDiagnostic, Dto.class, "private write details");
                          }
                          writes.add(method.getName());
                          if (failWrite) {
                            throw new IllegalStateException("secret");
                          }
                          writtenValues.add(args[0]);
                          nullableTypes.add((Type) args[1]);
                          options.add((ResourceWriteOptions) args[2]);
                          ((ByteArrayOutputStream) args[3])
                              .write("nullable-document".getBytes(StandardCharsets.UTF_8));
                          yield null;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                      });
      documents =
          (JsonApiDocuments)
              Proxy.newProxyInstance(
                  JsonApiDocuments.class.getClassLoader(),
                  new Class<?>[] {JsonApiDocuments.class},
                  (proxy, method, args) -> {
                    if (method.getName().equals("read")) {
                      patchOperations.add("read");
                      readBody =
                          new String(
                              ((InputStream) args[0]).readAllBytes(), StandardCharsets.UTF_8);
                      var readContext = (DocumentReadContext) args[1];
                      assertEquals(PrimaryDataKind.RESOURCE, readContext.primaryDataKind());
                      assertEquals(
                          DocumentUsage.UPDATE_REQUEST,
                          readContext.validationContext().documentUsage());
                      assertEquals(
                          PATCH_IDENTITY,
                          readContext.validationContext().expectedEndpointIdentity());
                      return patchDocument;
                    }
                    if (method.getName().equals("write") && args[0] instanceof JsonApiDocument) {
                      error = (JsonApiDocument) args[0];
                      return "{\"errors\":[{\"title\":\"Safe binding error\"}]}";
                    }
                    throw new UnsupportedOperationException(method.getName());
                  });
      patches =
          (JsonApiPatches)
              Proxy.newProxyInstance(
                  JsonApiPatches.class.getClassLoader(),
                  new Class<?>[] {JsonApiPatches.class},
                  (proxy, method, args) -> {
                    patchOperations.add(method.getName());
                    assertSame(patchDocument, args[0]);
                    if (patchFailure != null) throw patchFailure;
                    readType = (Type) args[1];
                    if (method.getName().equals("bindPatchWithSources")) {
                      if (unsupportedSources) {
                        throw new UnsupportedOperationException("Unsupported source-aware bind");
                      }
                      return new RecordedBinding<>(new GenericDto<>("resolved-patch"));
                    }
                    if (method.getName().equals("bindCommand")) {
                      return new PatchCommand<>(Dto.class, "42", List.of());
                    }
                    throw new UnsupportedOperationException(method.getName());
                  });
      runtime =
          (JsonApi)
              Proxy.newProxyInstance(
                  JsonApi.class.getClassLoader(),
                  new Class<?>[] {JsonApi.class},
                  (proxy, method, args) -> {
                    if (method.getName().equals("resources")) return resources;
                    if (method.getName().equals("documents")) return documents;
                    if (method.getName().equals("patches")) return patches;
                    throw new UnsupportedOperationException(method.getName());
                  });
    }
  }

  private record RecordedBinding<T>(T resource) implements BoundResource<T> {
    @Override
    public BindingSource source(List<String> logicalPath) {
      if (logicalPath.isEmpty()) {
        return new BindingSource(BindingSource.Presence.PRESENT_VALUE, MappingLocation.of("data"));
      }
      if (logicalPath.equals(List.of("name"))) {
        return new BindingSource(
            BindingSource.Presence.PRESENT_VALUE,
            MappingLocation.of("data", "attributes", "display/name"));
      }
      return new BindingSource(BindingSource.Presence.UNRESOLVED, null);
    }
  }
}
