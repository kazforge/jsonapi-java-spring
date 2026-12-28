package com.kazforge.jsonapi.spring.webmvc.error;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.kazforge.jsonapi.api.*;
import com.kazforge.jsonapi.core.aggregate.ValidationContext;
import com.kazforge.jsonapi.core.model.*;
import com.kazforge.jsonapi.core.validation.DocumentUsage;
import com.kazforge.jsonapi.core.validation.EndpointIdentity;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.core.validation.ValidationRuleCode;
import com.kazforge.jsonapi.diagnostic.*;
import com.kazforge.jsonapi.document.DocumentReadContext;
import com.kazforge.jsonapi.document.PrimaryDataKind;
import com.kazforge.jsonapi.mapping.MappedDocument;
import com.kazforge.jsonapi.representation.RepresentationSelection;
import com.kazforge.jsonapi.spring.webmvc.JsonApiEndpoint;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiDocumentResponseWriter;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiNullableResponse;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResourceHttpMessageConverter;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiResponse;
import com.kazforge.jsonapi.spring.webmvc.document.JsonApiToOneRelationship;
import com.kazforge.jsonapi.spring.webmvc.media.*;
import com.kazforge.jsonapi.spring.webmvc.request.*;
import jakarta.servlet.http.HttpServletResponse;
import java.io.*;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.BiConsumer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.RequestEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.MethodArgumentConversionNotSupportedException;
import org.springframework.web.server.ResponseStatusException;

class JsonApiProtocolTest {
  private final RecordingRuntime runtime = new RecordingRuntime();
  private final AdvancedController advanced = new AdvancedController(runtime);
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    mvc =
        MockMvcBuilders.standaloneSetup(new Controller(), advanced)
            .addInterceptors(
                new JsonApiMediaNegotiationInterceptor(), new JsonApiRequestContextInterceptor())
            .setCustomArgumentResolvers(new JsonApiRequestContextArgumentResolver())
            .setControllerAdvice(new JsonApiMediaNegotiationAdvice())
            .setHandlerExceptionResolvers(new JsonApiProtocolExceptionResolver(runtime))
            .build();
  }

  @ParameterizedTest
  @CsvSource({
    "sort=,INVALID_SORT_SYNTAX,sort",
    "include=%ZZ,MALFORMED_ENCODING,include",
    "fields=title,INVALID_PARAMETER_SHAPE,fields",
    "%ZZ=x,MALFORMED_ENCODING,"
  })
  void queryErrorsAreSafe(String input, String code, String parameter) throws Exception {
    mvc.perform(
            get("/api")
                .with(r -> {
                  r.setQueryString(input);
                  return r;
                }))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType("application/vnd.api+json"))
        .andExpect(header().string("Vary", "Accept"));
    ErrorObject error = runtime.error();
    assertEquals(code, error.code());
    assertEquals("400", error.status());
    assertEquals("Invalid query parameter", error.title());
    assertEquals(parameter, error.source() == null ? null : error.source().parameter());
    assertNull(error.detail());
  }

  @Test
  void validatesTheCompleteInheritedResourceTypeBeforeAConditionalBodylessResponse()
      throws Exception {
    var controller = new MutationController();
    var configuredMvc =
        mutationMvc(
            controller,
            (type, selection) -> {
              var generic = assertInstanceOf(ParameterizedType.class, type);
              assertEquals(Payload.class, generic.getRawType());
              assertArrayEquals(new Type[] {String.class}, generic.getActualTypeArguments());
              assertTrue(selection.includeRequested());
              assertEquals(List.of(), selection.includePaths());
              assertEquals(Map.of("payloads", List.of()), selection.fieldsets());
            });
    configuredMvc
        .perform(post("/mutation").queryParam("include", "").queryParam("fields[payloads]", ""))
        .andExpect(status().isNoContent());
    assertEquals(1, controller.calls);
  }

  @Test
  void retainsTheExactOwnerWhenProjectingAnInheritedCollectionResponse() throws Exception {
    var controller = new MutationController();
    Type expected = new ParameterizedTypeReference<Owner<String>.Resource>() {}.getType();
    var configuredMvc =
        mutationMvc(
            controller,
            (type, selection) -> {
              assertEquals(expected, type);
              assertEquals(type, expected);
              assertEquals(expected.hashCode(), type.hashCode());
            });
    configuredMvc
        .perform(post("/mutation/owned").queryParam("fields[owned]", "title"))
        .andExpect(status().isNoContent())
        .andExpect(header().string("X-Representation", "owned"));
    assertEquals(1, controller.calls);
  }

  @ParameterizedTest
  @CsvSource({
    "INVALID_INCLUDE_PATH,include,unknown",
    "INVALID_FIELDSET_FIELD,fields[payloads],unknown"
  })
  void preservesProvenSelectionDiagnosticsBeforeInvokingNullableMutation(
      MappingDiagnostic diagnostic, String parameter, String value) throws Exception {
    var controller = new MutationController();
    var configuredMvc =
        mutationMvc(
            controller,
            (type, selection) -> {
              var resource = assertInstanceOf(ParameterizedType.class, type);
              assertEquals(Payload.class, resource.getRawType());
              assertArrayEquals(new Type[] {String.class}, resource.getActualTypeArguments());
              throw JsonApiMappingException.forParameter(diagnostic, null, parameter, "private");
            });
    configuredMvc
        .perform(
            post("/mutation/nullable")
                .queryParam("fields[unrelated]", "name")
                .queryParam(parameter, value))
        .andExpect(status().isBadRequest());
    ErrorObject error = runtime.error();
    assertEquals(diagnostic.name(), error.code());
    var source = Objects.requireNonNull(error.source());
    assertEquals(parameter, source.parameter());
    assertNull(source.pointer());
    assertNull(error.detail());
    assertEquals(0, controller.calls);
  }

  @Test
  void explicitMutationWriterKeepsItsOwnSelectionPolicy() throws Exception {
    mvc.perform(post("/raw").queryParam("include", "author")).andExpect(status().isAccepted());
    assertEquals("Advanced", runtime.error().title());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/raw-linkage",
        "/raw-linkage/optional",
        "/raw-linkage/entity",
        "/raw-linkage/request-entity"
      })
  void explicitLinkageWriterStillRejectsIncludeWhenItsOptionalBodyWouldBindLinkage(String path)
      throws Exception {
    mvc.perform(post(path).queryParam("include", "author")).andExpect(status().isBadRequest());
    assertEquals("DISALLOWED_INCLUDE_PATH", runtime.error().code());
    assertEquals("include", Objects.requireNonNull(runtime.error().source()).parameter());
    assertEquals(0, advanced.linkageCalls);

    mvc.perform(post(path).queryParam("include", "")).andExpect(status().isAccepted());
    assertEquals(1, advanced.linkageCalls);
  }

  @Test
  void applicationOwnedToOneRelationshipChecksIncludeOnlyOnPatch() throws Exception {
    mvc.perform(patch("/raw-linkage/one").queryParam("include", "author"))
        .andExpect(status().isBadRequest());
    assertEquals("DISALLOWED_INCLUDE_PATH", runtime.error().code());
    assertEquals("include", Objects.requireNonNull(runtime.error().source()).parameter());
    assertEquals(0, advanced.linkageCalls);

    for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.DELETE)) {
      mvc.perform(request(method, "/raw-linkage/one").queryParam("include", "author"))
          .andExpect(status().isAccepted());
      assertEquals("Advanced to-one linkage", runtime.error().title());
    }
    assertEquals(2, advanced.linkageCalls);
  }

  @Test
  void refusesAmbiguousTypesBeforeUsingTheRuntime() throws Exception {
    var controller = new MutationController();
    var configuredMvc =
        mutationMvc(controller, (type, selection) -> fail("No resource type is available"));
    for (String path :
        List.of(
            "/mutation/unknown",
            "/mutation/wildcard",
            "/mutation/wildcard-owner",
            "/mutation/async")) {
      configuredMvc
          .perform(post(path).queryParam("include", "author"))
          .andExpect(status().isInternalServerError());
      assertEquals("RESOURCE_BINDING_FAILED", runtime.error().code());
      assertNull(runtime.error().source());
    }
    assertEquals(0, controller.calls);
  }

  @Test
  void rejectsUnsupportedBodylessSelectionsAndKeepsEmptyInclude() throws Exception {
    var controller = new MutationController();
    var configuredMvc =
        mutationMvc(controller, (type, selection) -> fail("Bodyless responses use no runtime"));
    configuredMvc
        .perform(
            post("/mutation/bodyless")
                .queryParam("include", "author")
                .queryParam("fields[payloads]", ""))
        .andExpect(status().isBadRequest());
    assertEquals("DISALLOWED_INCLUDE_PATH", runtime.error().code());
    assertEquals("include", Objects.requireNonNull(runtime.error().source()).parameter());
    configuredMvc
        .perform(post("/mutation/bodyless").queryParam("fields[payloads]", ""))
        .andExpect(status().isBadRequest());
    assertEquals("DISALLOWED_FIELD", runtime.error().code());
    assertEquals("fields[payloads]", Objects.requireNonNull(runtime.error().source()).parameter());
    assertEquals(0, controller.calls);
    configuredMvc
        .perform(post("/mutation/bodyless").queryParam("include", ""))
        .andExpect(status().isNoContent());
    assertEquals(1, controller.calls);
  }

  @Test
  void rejectsUnconfiguredOrUnsupportedRuntimeAndUnprovenAttribution() throws Exception {
    var controller = new MutationController();
    var legacy =
        MockMvcBuilders.standaloneSetup(controller)
            .addInterceptors(new JsonApiRequestContextInterceptor())
            .setHandlerExceptionResolvers(new JsonApiProtocolExceptionResolver(runtime))
            .build();
    legacy
        .perform(post("/mutation").queryParam("include", "author"))
        .andExpect(status().isInternalServerError());
    assertEquals("RESOURCE_BINDING_FAILED", runtime.error().code());

    List<RuntimeException> failures =
        List.of(
            new UnsupportedOperationException("private"),
            JsonApiMappingException.forParameter(
                MappingDiagnostic.INVALID_INCLUDE_PATH, null, "fields[payloads]", "private"),
            JsonApiMappingException.forParameter(
                MappingDiagnostic.INVALID_FIELDSET_FIELD, null, "fields[other]", "private"),
            JsonApiMappingException.forParameter(
                MappingDiagnostic.INCLUDED_RESOURCE_NOT_MATERIALIZED, null, "include", "private"),
            JsonApiMappingException.withoutLocation(
                MappingDiagnostic.INVALID_INCLUDE_PATH, null, "private"));
    for (RuntimeException failure : failures) {
      var configuredMvc =
          mutationMvc(
              controller,
              (type, selection) -> {
                throw failure;
              });
      configuredMvc
          .perform(
              post("/mutation").queryParam("include", "author").queryParam("fields[payloads]", ""))
          .andExpect(status().isInternalServerError());
      assertEquals("RESOURCE_BINDING_FAILED", runtime.error().code());
      assertNull(runtime.error().source());
      assertNull(runtime.error().detail());
    }
    assertEquals(0, controller.calls);
  }

  private MockMvc mutationMvc(
      MutationController controller, BiConsumer<Type, RepresentationSelection> validate) {
    var resourceRuntime =
        new RecordingRuntime() {
          @Override
          public JsonApiResources resources() {
            return (JsonApiResources)
                Proxy.newProxyInstance(
                    JsonApiResources.class.getClassLoader(),
                    new Class<?>[] {JsonApiResources.class},
                    (proxy, method, args) -> {
                      assertEquals("validateRepresentation", method.getName());
                      validate.accept((Type) args[0], (RepresentationSelection) args[1]);
                      return null;
                    });
          }
        };
    return MockMvcBuilders.standaloneSetup(controller)
        .addInterceptors(new JsonApiRequestContextInterceptor(resourceRuntime))
        .setHandlerExceptionResolvers(new JsonApiProtocolExceptionResolver(runtime))
        .build();
  }

  @Test
  void negotiationWinsOverInvalidQuery() throws Exception {
    mvc.perform(get("/api").queryParam("sort", "").header("Accept", "application/json"))
        .andExpect(status().isNotAcceptable())
        .andExpect(content().contentType("application/vnd.api+json"));
    assertEquals("Accept", Objects.requireNonNull(runtime.error().source()).header());
    assertEquals("406", runtime.error().status());
    assertEquals("NOT_ACCEPTABLE", runtime.error().code());
    assertEquals("Not Acceptable", runtime.error().title());
    mvc.perform(
            post("/api").queryParam("sort", "").contentType("application/json").content("secret"))
        .andExpect(status().isUnsupportedMediaType());
    assertEquals("Content-Type", Objects.requireNonNull(runtime.error().source()).header());
    assertEquals("415", runtime.error().status());
    assertEquals("UNSUPPORTED_MEDIA_TYPE", runtime.error().code());
    assertEquals("Unsupported Media Type", runtime.error().title());
  }

  @Test
  void springMediaFailuresKeepTheirDiagnosticsAndSupportedTypes() throws Exception {
    var resolver = new JsonApiProtocolExceptionResolver(runtime);
    var request = new MockHttpServletRequest();
    var response = new MockHttpServletResponse();
    var handler = new HandlerMethod(new Controller(), "api", JsonApiRequestContext.class);
    var supported = List.of(MediaType.APPLICATION_JSON);
    resolver.resolveException(
        request, response, handler, new HttpMediaTypeNotAcceptableException(supported));
    assertEquals("NOT_ACCEPTABLE", runtime.error().code());
    assertEquals("Accept", Objects.requireNonNull(runtime.error().source()).header());
    assertEquals("application/json", response.getHeader("Accept"));

    response.reset();
    resolver.resolveException(
        request,
        response,
        handler,
        new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, supported, HttpMethod.PATCH));
    assertEquals("UNSUPPORTED_MEDIA_TYPE", runtime.error().code());
    assertEquals("Content-Type", Objects.requireNonNull(runtime.error().source()).header());
    assertEquals("application/json", response.getHeader("Accept"));
    assertEquals("application/json", response.getHeader("Accept-Patch"));
  }

  @Test
  void readFailureAndOrdinaryEndpoints() throws Exception {
    var result = mvc.perform(get("/read")).andExpect(status().isBadRequest()).andReturn();
    assertFalse(result.getResponse().getContentAsString().contains("secret"));
    assertEquals("MALFORMED_JSON", runtime.error().code());
    mvc.perform(get("/plain").queryParam("sort", "").accept("text/plain"))
        .andExpect(status().isOk())
        .andExpect(content().string("plain"));
    assertThrows(jakarta.servlet.ServletException.class, () -> mvc.perform(get("/domain")));
  }

  @Test
  void unsupportedMvcArgumentConversionIsAServerFailure() throws Exception {
    var result =
        mvc.perform(get("/unsupported/private-value"))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentType("application/vnd.api+json"))
            .andReturn();
    assertInstanceOf(
        MethodArgumentConversionNotSupportedException.class, result.getResolvedException());
    ErrorObject error = runtime.error();
    assertEquals("RESOURCE_BINDING_FAILED", error.code());
    assertEquals("Internal Server Error", error.title());
    assertNull(error.detail());
    assertNull(error.source());
  }

  @Test
  void unknownAndUnmarkedFailuresAreNotClaimed() throws Exception {
    var resolver = new JsonApiProtocolExceptionResolver(runtime);
    var request = new MockHttpServletRequest();
    var response = new MockHttpServletResponse();
    var handler = new HandlerMethod(new Controller(), "api", JsonApiRequestContext.class);
    assertNull(
        resolver.resolveException(
            request, response, handler, new IllegalArgumentException("secret")));
    assertNull(
        resolver.resolveException(
            request, response, handler, new TypeMismatchException("secret", Integer.class)));
    assertNull(
        resolver.resolveException(
            request, response, handler, new ResponseStatusException(HttpStatus.FOUND)));
    assertNull(
        resolver.resolveException(
            request,
            response,
            handler,
            new IllegalStateException(new ResponseStatusException(HttpStatus.NOT_FOUND))));
    assertNull(
        resolver.resolveException(
            request, response, null, new ResponseStatusException(HttpStatus.NOT_FOUND)));
    assertNull(
        resolver.resolveException(
            request,
            response,
            new HandlerMethod(new Controller(), "plain"),
            new com.kazforge.jsonapi.query.JsonApiQueryException(
                com.kazforge.jsonapi.query.QueryDiagnostic.INVALID_SORT_SYNTAX, "sort", "secret")));
  }

  @ParameterizedTest
  @MethodSource("documentAndStatusFailures")
  void failuresPreserveStatusCodeAndSafeTitle(
      Exception failure, int status, String code, String title) throws Exception {
    var response = new MockHttpServletResponse();
    var handler = new HandlerMethod(new Controller(), "api", JsonApiRequestContext.class);
    assertNotNull(
        new JsonApiProtocolExceptionResolver(runtime)
            .resolveException(new MockHttpServletRequest(), response, handler, failure));
    ErrorObject error = runtime.error();
    assertEquals(status, response.getStatus());
    assertEquals(Integer.toString(status), error.status());
    assertEquals(code, error.code());
    assertEquals(title, error.title());
    assertNull(error.detail());
    assertNull(error.source());
    assertEquals("application/vnd.api+json", response.getContentType());
  }

  static java.util.stream.Stream<Arguments> documentAndStatusFailures() {
    var input =
        new org.springframework.http.server.ServletServerHttpRequest(new MockHttpServletRequest());
    var read =
        new JsonApiDocumentReadException(
            CodecFailureCategory.AGGREGATE_VALIDATION,
            "/private",
            SourceLocation.UNKNOWN,
            "secret");
    var mapping = new JsonApiMappingException(MappingDiagnostic.RESOURCE_TYPE_MISMATCH, "secret");
    var rejectedId =
        new JsonApiMappingException(MappingDiagnostic.CLIENT_GENERATED_ID_NOT_ALLOWED, "secret");
    return java.util.stream.Stream.of(
        Arguments.of(
            new HttpMessageNotReadableException(
                "secret",
                new JsonApiDocumentReadException(
                    CodecFailureCategory.AGGREGATE_VALIDATION,
                    "/data/id",
                    SourceLocation.UNKNOWN,
                    ValidationRuleCode.ENDPOINT_IDENTITY_MISMATCH,
                    "private route identity"),
                input),
            409,
            "ENDPOINT_IDENTITY_MISMATCH",
            "Resource identity conflicts with endpoint"),
        Arguments.of(
            new HttpMessageNotReadableException("secret", input),
            400,
            "INVALID_REQUEST_DOCUMENT",
            "Invalid JSON:API resource document"),
        Arguments.of(
            new HttpMessageNotReadableException("secret", new IOException("private"), input),
            500,
            "RESOURCE_BINDING_FAILED",
            "Internal Server Error"),
        Arguments.of(read, 400, "AGGREGATE_VALIDATION", "Invalid JSON:API document"),
        Arguments.of(
            new HttpMessageNotReadableException("secret", read, input),
            400,
            "AGGREGATE_VALIDATION",
            "Invalid JSON:API document"),
        Arguments.of(
            new HttpMessageNotReadableException("secret", mapping, input),
            400,
            "RESOURCE_TYPE_MISMATCH",
            "Invalid JSON:API resource document"),
        Arguments.of(
            new HttpMessageNotWritableException("secret"),
            500,
            "RESPONSE_SERIALIZATION_FAILED",
            "Internal Server Error"),
        Arguments.of(
            new HttpMessageConversionException("secret"),
            500,
            "RESOURCE_BINDING_FAILED",
            "Internal Server Error"),
        Arguments.of(new ArticleGone(), 410, null, "Gone"),
        Arguments.of(
            new ResponseStatusException(HttpStatus.FORBIDDEN, null, mapping),
            403,
            null,
            "Forbidden"),
        Arguments.of(
            new ResponseStatusException(
                HttpStatus.FORBIDDEN, null, new IllegalStateException(rejectedId)),
            403,
            null,
            "Forbidden"),
        Arguments.of(
            new ResponseStatusException(HttpStatus.CONFLICT, null, rejectedId),
            409,
            null,
            "Conflict"),
        Arguments.of(
            new ResponseStatusException(599, "secret", null), 599, null, "Internal Server Error"));
  }

  @Test
  void patchPassesRequestIdentityToNeutralReaderAndStopsOnValidationFailure() throws Exception {
    var identity = new EndpointIdentity("articles", "42");
    var failure =
        new JsonApiDocumentReadException(
            CodecFailureCategory.AGGREGATE_VALIDATION,
            "/data/id",
            SourceLocation.UNKNOWN,
            ValidationRuleCode.ENDPOINT_IDENTITY_MISMATCH,
            "secret");
    var input = new MockHttpInputMessage(new byte[] {1});
    var body = input.getBody();
    var reader =
        new RecordingRuntime() {
          @Override
          @NullMarked
          public JsonApiDocument read(InputStream json, DocumentReadContext context) {
            assertSame(body, json);
            assertEquals(PrimaryDataKind.RESOURCE, context.primaryDataKind());
            assertEquals(DocumentUsage.UPDATE_REQUEST, context.validationContext().documentUsage());
            assertEquals(identity, context.validationContext().expectedEndpointIdentity());
            throw failure;
          }

          @Override
          @NullMarked
          public JsonApiPatches patches() {
            throw new AssertionError("Invalid documents must not reach PATCH binding");
          }
        };
    var request = new MockHttpServletRequest("PATCH", "/articles/42");
    new JsonApiRequestContextInterceptor()
        .preHandle(
            request,
            new MockHttpServletResponse(),
            new HandlerMethod(new Controller(), "api", JsonApiRequestContext.class));
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    try {
      var converter =
          new JsonApiResourceHttpMessageConverter(
              reader,
              current -> {
                assertSame(request, current);
                return identity;
              });
      var wrapped =
          assertThrows(
              HttpMessageNotReadableException.class, () -> converter.read(Object.class, input));
      assertSame(failure, wrapped.getCause());
    } finally {
      RequestContextHolder.resetRequestAttributes();
    }
  }

  @Test
  void writerPreservesDocumentAndHandlesFailureWithoutRecursion() throws Exception {
    var writer = new JsonApiDocumentResponseWriter(runtime);
    var document = JsonApiDocument.withError(ErrorObject.ofTitle("Explicit advanced error"));
    var response = new MockHttpServletResponse();
    response.setHeader("Vary", "Accept-Encoding");
    writer.write(document, 409, response);
    assertSame(document, runtime.last);
    assertEquals(409, response.getStatus());
    assertTrue(response.getHeaders("Vary").contains("Accept-Encoding"));
    assertTrue(response.getContentAsString().contains("\"jsonapi\""));
    writer.write(document, ValidationContext.defaults(), 200, response);
    assertEquals(500, response.getStatus());
    assertEquals("RESPONSE_SERIALIZATION_FAILED", runtime.error().code());
    runtime.failures = 1;
    writer.write(document, 200, response);
    assertEquals(500, response.getStatus());
    assertEquals("RESPONSE_SERIALIZATION_FAILED", runtime.error().code());
    assertEquals("500", runtime.error().status());
    assertEquals("Internal Server Error", runtime.error().title());
    runtime.failures = 2;
    writer.write(document, 200, response);
    assertEquals(0, response.getContentAsByteArray().length);
    assertEquals(500, response.getStatus());
    assertThrows(IllegalArgumentException.class, () -> writer.write(document, 600, response));
    response.flushBuffer();
    int calls = runtime.calls;
    writer.write(document, 200, response);
    assertEquals(calls, runtime.calls);
  }

  @Test
  void writerPreservesExistingAcceptAndWildcardVary() throws Exception {
    for (String vary : List.of("accept", "*")) {
      var response = new MockHttpServletResponse();
      response.setHeader("Vary", vary);
      new JsonApiDocumentResponseWriter(runtime)
          .write(JsonApiDocument.withError(ErrorObject.ofTitle("x")), 400, response);
      assertEquals(List.of(vary), List.copyOf(response.getHeaders("Vary")));
    }
  }

  @Test
  void rawResponseAndAsyncFailureUseTheCombinedFoundation() throws Exception {
    mvc.perform(get("/raw").queryParam("include", "author"))
        .andExpect(status().isAccepted())
        .andExpect(content().contentType("application/vnd.api+json"))
        .andExpect(header().string("Vary", "Accept"));
    assertEquals("Advanced", runtime.error().title());
    var pending = mvc.perform(get("/async")).andReturn();
    assertTrue(pending.getRequest().isAsyncStarted());
    pending.getAsyncResult();
    mvc.perform(asyncDispatch(pending)).andExpect(status().isBadRequest());
    assertEquals("DUPLICATE_MEMBER", runtime.error().code());
  }

  @ParameterizedTest
  @CsvSource({"UTF-8", "UTF-16", "ISO-8859-1"})
  void selectedWriterCannotRecodeProtocolErrors(String encoding) throws Exception {
    var response = new ModeAwareResponse();
    response.setCharacterEncoding(encoding);
    response.getWriter().write("discarded secret");
    response.setHeader("Access-Control-Allow-Origin", "https://example.com");
    response.setHeader("Vary", "Origin");
    response.addHeader("Set-Cookie", "first=1");
    response.addHeader("Set-Cookie", "second=2");
    response.setContentLength(999);
    runtime.json = "{\"errors\":[{\"title\":\"café 日本語\"}]}";
    var failure = new ErrorResponseException(HttpStatus.UNAUTHORIZED);
    failure.setTitle("secret title");
    failure.setDetail("secret detail");
    var headers = failure.getHeaders();
    headers.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
    headers.setContentLength(1234);
    headers.set("content-encoding", "gzip");
    headers.set(HttpHeaders.TRANSFER_ENCODING, "chunked");
    headers.set(HttpHeaders.ETAG, "\"previous-body\"");
    headers.add(HttpHeaders.VARY, "Accept-Encoding");
    headers.add(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"example\"");
    headers.add(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    resolveApiFailure(response, failure);
    assertEquals(401, response.getStatus());
    assertEquals("Unauthorized", runtime.error().title());
    assertNull(runtime.error().code());
    assertNull(runtime.error().detail());
    assertNull(runtime.error().source());
    assertArrayEquals(
        runtime.json.getBytes(java.nio.charset.StandardCharsets.UTF_8),
        response.getContentAsByteArray());
    assertEquals("application/vnd.api+json", response.getContentType());
    assertEquals(response.getContentAsByteArray().length, response.getContentLength());
    assertNull(response.getHeader("Content-Encoding"));
    assertNull(response.getHeader("Transfer-Encoding"));
    assertNull(response.getHeader("ETag"));
    assertEquals("https://example.com", response.getHeader("Access-Control-Allow-Origin"));
    assertEquals(List.of("first=1", "second=2"), List.copyOf(response.getHeaders("Set-Cookie")));
    assertEquals(
        List.of("Origin", "Accept-Encoding", "Accept"), List.copyOf(response.getHeaders("Vary")));
    assertEquals(
        List.of("Basic realm=\"example\"", "Bearer"),
        List.copyOf(response.getHeaders("WWW-Authenticate")));
  }

  @Test
  void serializationFallbackDropsExceptionHeadersEvenWhenTheStatusIsUnchanged() throws Exception {
    runtime.failures = 1;
    var failure = new ErrorResponseException(HttpStatus.INTERNAL_SERVER_ERROR);
    failure.getHeaders().set(HttpHeaders.RETRY_AFTER, "30");
    var response = new MockHttpServletResponse();
    resolveApiFailure(response, failure);
    assertEquals(500, response.getStatus());
    assertEquals("RESPONSE_SERIALIZATION_FAILED", runtime.error().code());
    assertNull(response.getHeader("Retry-After"));
  }

  @Test
  void declaredMethodNotAllowedPreservesAllowOnMatchedHandlers() throws Exception {
    var response = new MockHttpServletResponse();
    resolveApiFailure(
        response, new HttpRequestMethodNotSupportedException("POST", List.of("GET", "PATCH")));
    assertEquals(405, response.getStatus());
    assertEquals("GET, PATCH", response.getHeader("Allow"));
    assertEquals("Method Not Allowed", runtime.error().title());
  }

  @Test
  void committedResponsesAreUntouchedByStatusErrors() throws Exception {
    var failure = new ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS);
    failure.getHeaders().set(HttpHeaders.RETRY_AFTER, "30");
    var response = new ModeAwareResponse();
    response.setCharacterEncoding("UTF-16");
    response.getWriter().write("existing");
    response.flushBuffer();
    int calls = runtime.calls;
    resolveApiFailure(response, failure);
    assertEquals(calls, runtime.calls);
    assertEquals(0, response.streamSelections);
    assertEquals(200, response.getStatus());
    assertEquals("existing", response.getContentAsString());
    assertNull(response.getHeader("Retry-After"));
  }

  @Test
  void uncommittedTransportFailureDropsExceptionHeadersWithoutRetrying() throws Exception {
    var broken =
        new ModeAwareResponse() {
          @Override
          public jakarta.servlet.ServletOutputStream getOutputStream() {
            var stream = super.getOutputStream();
            return new jakarta.servlet.ServletOutputStream() {
              @Override
              public boolean isReady() {
                return true;
              }

              @Override
              public void setWriteListener(jakarta.servlet.WriteListener listener) {
                throw new UnsupportedOperationException(
                    "This fixture supports blocking writes only");
              }

              @Override
              public void write(int value) throws IOException {
                stream.write(value);
                throw new IOException("transport failure");
              }
            };
          }
        };
    broken.addHeader("Vary", "Origin");
    broken.addHeader("Vary", "User-Agent");
    var failure = new ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS);
    failure.getHeaders().set(HttpHeaders.RETRY_AFTER, "30");
    failure.getHeaders().add("vary", "Accept-Encoding");

    resolveApiFailure(broken, failure);
    assertEquals(1, broken.streamSelections);
    assertEquals(500, broken.getStatus());
    assertEquals(0, broken.getContentLength());
    assertEquals(0, broken.getContentAsByteArray().length);
    assertNull(broken.getHeader("Retry-After"));
    assertEquals(List.of("Origin", "User-Agent", "Accept"), List.copyOf(broken.getHeaders("Vary")));
  }

  private void resolveApiFailure(MockHttpServletResponse response, Exception failure)
      throws NoSuchMethodException {
    assertNotNull(
        new JsonApiProtocolExceptionResolver(runtime)
            .resolveException(
                new MockHttpServletRequest(),
                response,
                new HandlerMethod(new Controller(), "api", JsonApiRequestContext.class),
                failure));
  }

  // Spring's mock does not enforce servlet writer/stream exclusion; this fixture does.
  static class ModeAwareResponse extends MockHttpServletResponse {
    private boolean writerSelected;
    private boolean streamSelected;
    int streamSelections;

    @Override
    public PrintWriter getWriter() throws UnsupportedEncodingException {
      if (streamSelected) {
        throw new IllegalStateException("Output stream already selected");
      }
      writerSelected = true;
      return super.getWriter();
    }

    @Override
    public jakarta.servlet.ServletOutputStream getOutputStream() {
      if (writerSelected) {
        throw new IllegalStateException("Writer already selected");
      }
      streamSelected = true;
      streamSelections++;
      return super.getOutputStream();
    }

    @Override
    public void reset() {
      super.reset();
      writerSelected = false;
      streamSelected = false;
    }
  }

  @JsonApiEndpoint
  @RestController
  static class AdvancedController {
    private final JsonApiDocumentResponseWriter writer;
    int linkageCalls;

    AdvancedController(JsonApi runtime) {
      writer = new JsonApiDocumentResponseWriter(runtime);
    }

    @RequestMapping(
        path = "/raw",
        method = {RequestMethod.GET, RequestMethod.POST})
    public void raw(JsonApiRequestContext context, HttpServletResponse response)
        throws IOException {
      assertTrue(context.representationSelection().includeRequested());
      writer.write(JsonApiDocument.withError(ErrorObject.ofTitle("Advanced")), 202, response);
    }

    @PostMapping("/raw-linkage")
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    public void rawLinkage(
        @RequestBody(required = false) @Nullable List<ResourceIdentifier> body,
        HttpServletResponse response)
        throws IOException {
      writeLinkage(response, "Advanced linkage");
    }

    @PostMapping("/raw-linkage/optional")
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    public void optionalLinkage(
        @RequestBody Optional<List<ResourceIdentifier>> body, HttpServletResponse response)
        throws IOException {
      writeLinkage(response, "Advanced optional linkage");
    }

    @PostMapping("/raw-linkage/entity")
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    public void entityLinkage(
        HttpEntity<List<ResourceIdentifier>> body, HttpServletResponse response)
        throws IOException {
      writeLinkage(response, "Advanced entity linkage");
    }

    @PostMapping("/raw-linkage/request-entity")
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    public void requestEntityLinkage(
        RequestEntity<List<ResourceIdentifier>> body, HttpServletResponse response)
        throws IOException {
      writeLinkage(response, "Advanced request entity linkage");
    }

    @RequestMapping(
        path = "/raw-linkage/one",
        method = {RequestMethod.POST, RequestMethod.PATCH, RequestMethod.DELETE})
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    public void oneLinkage(
        @RequestBody(required = false) @Nullable JsonApiToOneRelationship body,
        HttpServletResponse response)
        throws IOException {
      writeLinkage(response, "Advanced to-one linkage");
    }

    private void writeLinkage(HttpServletResponse response, String title) throws IOException {
      linkageCalls++;
      writer.write(JsonApiDocument.withError(ErrorObject.ofTitle(title)), 202, response);
    }

    @GetMapping("/async")
    public java.util.concurrent.Callable<String> async() {
      return () -> {
        throw new JsonApiDocumentReadException(
            CodecFailureCategory.DUPLICATE_MEMBER, "", SourceLocation.UNKNOWN, "secret");
      };
    }
  }

  @RestController
  static class Controller {
    @JsonApiEndpoint
    @RequestMapping("/api")
    public String api(JsonApiRequestContext context) {
      return "{}";
    }

    @JsonApiEndpoint
    @GetMapping("/read")
    public String read(jakarta.servlet.http.HttpServletResponse response) throws IOException {
      response.setCharacterEncoding("UTF-16");
      response.getWriter().write("discarded secret");
      throw new JsonApiDocumentReadException(
          CodecFailureCategory.MALFORMED_JSON, "", SourceLocation.UNKNOWN, "secret");
    }

    @GetMapping("/plain")
    public String plain() {
      return "plain";
    }

    @JsonApiEndpoint
    @GetMapping("/unsupported/{id}")
    public void unsupported(@PathVariable("id") UnsupportedId id) {
      fail("An unsupported argument reached the handler: " + id);
    }

    @JsonApiEndpoint
    @GetMapping("/domain")
    public String domain() {
      throw new IllegalStateException("secret");
    }
  }

  interface UnsupportedId {}

  record Payload<T>(T value) {}

  static class Owner<T> {
    class Resource {
      Owner<T> owner() {
        return Owner.this;
      }
    }
  }

  abstract static class GenericMutation<T> {
    int calls;

    @PostMapping("/mutation")
    ResponseEntity<JsonApiResponse<List<Payload<T>>>> selected() {
      calls++;
      return ResponseEntity.noContent().build();
    }

    @PostMapping("/mutation/owned")
    ResponseEntity<JsonApiResponse<List<Owner<T>.Resource>>> owned() {
      calls++;
      return ResponseEntity.noContent().header("X-Representation", "owned").build();
    }
  }

  @RestController
  @JsonApiEndpoint
  static class MutationController extends GenericMutation<String> {
    @PostMapping("/mutation/nullable")
    JsonApiNullableResponse<Payload<String>> nullable() {
      calls++;
      return JsonApiNullableResponse.of(null);
    }

    @PostMapping("/mutation/bodyless")
    ResponseEntity<Void> bodyless() {
      calls++;
      return ResponseEntity.noContent().build();
    }

    @PostMapping("/mutation/unknown")
    ResponseEntity<Object> unknown() {
      calls++;
      return ResponseEntity.ok(new Payload<>("unknown"));
    }

    @PostMapping("/mutation/wildcard")
    ResponseEntity<List<? extends Payload<String>>> wildcard() {
      calls++;
      return ResponseEntity.ok(List.of(new Payload<>("wildcard")));
    }

    @PostMapping("/mutation/wildcard-owner")
    ResponseEntity<Owner<? extends CharSequence>.Resource> wildcardOwner() {
      calls++;
      return ResponseEntity.accepted().build();
    }

    @PostMapping("/mutation/async")
    java.util.concurrent.Callable<Payload<String>> asyncMutation() {
      calls++;
      return () -> new Payload<>("unexpected");
    }
  }

  @Retention(RetentionPolicy.RUNTIME)
  @ResponseStatus(code = HttpStatus.GONE, reason = "private reason")
  @interface Gone {}

  @Gone
  static class ArticleGone extends RuntimeException {}

  // A neutral contract double: records the complete document and emits a fixed, runtime-owned
  // representation. Production is never responsible for JSON serialization or runtime defaults.
  static class RecordingRuntime implements JsonApi, JsonApiDocuments {
    JsonApiDocument last = JsonApiDocument.withError(ErrorObject.ofTitle("Initial"));
    int failures;
    int calls;
    String json = "{\"errors\":[{\"title\":\"Safe error\"}],\"jsonapi\":{\"version\":\"1.1\"}}";

    ErrorObject error() {
      return Objects.requireNonNull(last.errors()).getFirst();
    }

    @Override
    public JsonApiDocuments documents() {
      return this;
    }

    @Override
    public JsonApiResources resources() {
      throw new UnsupportedOperationException();
    }

    @Override
    public JsonApiRelationships relationships() {
      throw new UnsupportedOperationException();
    }

    @Override
    public JsonApiPatches patches() {
      throw new UnsupportedOperationException();
    }

    @Override
    public String write(JsonApiDocument document) {
      calls++;
      last = document;
      if (failures > 0) {
        failures--;
        throw new IllegalStateException("secret");
      }
      return json;
    }

    @Override
    public JsonApiDocument read(String json, DocumentReadContext context) {
      throw new UnsupportedOperationException();
    }

    @Override
    public JsonApiDocument read(InputStream json, DocumentReadContext context) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void write(JsonApiDocument document, OutputStream out) {
      throw new UnsupportedOperationException();
    }

    @Override
    public String write(MappedDocument document) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void write(MappedDocument document, OutputStream out) {
      throw new UnsupportedOperationException();
    }
  }
}
