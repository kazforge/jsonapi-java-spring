package com.kazforge.jsonapi.spring.springdoc;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.annotation.*;
import com.kazforge.jsonapi.annotation.*;
import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.*;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.jackson3.JsonApiJackson3;
import com.kazforge.jsonapi.mapping.ResourceReference;
import com.kazforge.jsonapi.patch.PatchPresence;
import com.kazforge.jsonapi.query.JsonApiQuery;
import com.kazforge.jsonapi.representation.*;
import com.kazforge.jsonapi.spring.webmvc.*;
import com.kazforge.jsonapi.spring.webmvc.document.*;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.request.*;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.models.examples.Example;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.BindParam;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    classes = SpringdocHttpTest.App.class,
    properties = "logging.level.com.kazforge.jsonapi.spring.springdoc=DEBUG",
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SpringdocHttpTest {
  interface Create {}

  interface Update {}

  @JsonApiResource(type = "people")
  interface People {}

  @JsonApiResource(type = "contributors")
  public record Person(
      @JsonApiId UUID id,
      @JsonApiAttribute String name,
      @JsonApiRelationship ResourceReference<Book, String> book) {}

  @JsonApiResource(type = "articles")
  public record Article(
      @JsonApiId String id,
      @JsonApiAttribute String title,
      @JsonApiAttribute @Nullable String body,
      @JsonApiRelationship ResourceReference<Person, UUID> author,
      @JsonApiRelationship List<ResourceReference<Person, UUID>> reviewers) {}

  @JsonApiResource(type = "sections")
  public record Section(
      @JsonApiId String id,
      @JsonApiRelationship ResourceReference<Section, String> parent,
      @JsonApiRelationship ResourceReference<Article, String> lead,
      @JsonApiRelationship ResourceReference<Book, String> book) {}

  @JsonApiResource(type = "articles")
  public record NewArticle(
      @JsonApiAttribute @NotBlank @Size(max = 200) String title,
      @JsonApiAttribute @Min(1) @Max(7) @Nullable Integer rating,
      @JsonApiAttribute @Pattern(regexp = "[A-Z]+") @Nullable String code,
      @JsonApiRelationship ResourceReference.ById<Person, UUID> author) {}

  @JsonApiResource(type = "articles")
  public record Changes(
      @JsonApiId String id,
      @JsonProperty("title")
          @JsonApiAttribute
          @Schema(description = "Short title")
          @NotBlank(groups = Create.class)
          @Size(max = 200, groups = Update.class)
          @Size(max = 5, groups = Create.class)
          String headline,
      @JsonApiAttribute @Schema(description = "Text or null to clear")
          PatchPresence<@Size(max = 12, groups = Update.class) String> body,
      @JsonApiAttribute @Schema(type = "string", pattern = "[A-Z]+", description = "Editorial code")
          PatchPresence<String> code) {}

  @JsonApiResource(type = "articles")
  public static final class Formatted {
    @JsonApiId public final String id;

    @JsonApiAttribute
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    public final Integer count;

    @JsonApiAttribute @NotBlank public final String name;

    @JsonCreator
    public Formatted(
        @JsonProperty("id") String id,
        @JsonProperty("count") Integer count,
        @JsonProperty("name") String name) {
      this.id = id;
      this.count = count;
      this.name = name;
    }
  }

  @JsonApiResource(type = "articles")
  public record Opaque(@JsonApiId String id, @JsonApiRelationship ResourceIdentifier editor) {}

  @JsonApiResource(type = "books")
  public static class Book {
    private String id;
    private String title;

    @JsonApiId
    public String getId() {
      return id;
    }

    public void setId(String id) {
      this.id = id;
    }

    @JsonApiAttribute
    @NotBlank(groups = Create.class)
    @Size(max = 10, groups = Create.class)
    @Pattern(regexp = "[A-Za-z]+", groups = Create.class)
    public String getTitle() {
      return title;
    }

    public void setTitle(String title) {
      this.title = title;
    }
  }

  interface BookNames {
    @JsonProperty("display-title")
    String getTitle();
  }

  @JsonApiResource(type = "books")
  public static final class BookEdit {
    @JsonApiId public final String id;

    @JsonApiAttribute
    @Size(max = 4, groups = Update.class)
    public final String title;

    @JsonApiAttribute public final PatchPresence<@NotNull(groups = Update.class) String> summary;

    @JsonCreator
    public BookEdit(
        @JsonProperty("id") String id,
        @JsonProperty("title") String title,
        @JsonProperty("summary") PatchPresence<String> summary) {
      this.id = id;
      this.title = title;
      this.summary = summary;
    }
  }

  enum State {
    DRAFT,
    PUBLISHED
  }

  public record Filter(JsonApiQuery requested) {}

  public record Search(
      @BindParam("filter[status]") State status,
      @BindParam("page[size]") @Min(1) @Max(20) Integer size,
      @BindParam("filter[tag]") @Size(max = 3) @Size(max = 5) List<@NotBlank String> tags,
      JsonApiQuery requested) {}

  public static final class Lookup {
    final String result;

    public Lookup(@BindParam("filter[code]") String code, @BindParam("page[number]") Integer page) {
      this.result = code + " " + page;
    }
  }

  @JsonApiResource(type = "notes")
  public record Note(
      @JsonApiId String id,
      @JsonApiAttribute @NotEmpty @Size(min = 2) String subject,
      @JsonApiAttribute @NotNull @Email String email,
      @JsonApiAttribute @Nullable State state,
      @JsonApiAttribute @Pattern(regexp = "x", flags = Pattern.Flag.CASE_INSENSITIVE) String tag,
      @JsonApiAttribute @Schema(description = "App policy", maxLength = 15, example = "custom")
          String alias) {}

  @JsonApiResource(type = "articles")
  public record ChangeAuthor(
      @JsonApiId String id,
      @JsonApiRelationship PatchPresence<ResourceReference.ById<Person, UUID>> author) {}

  @JsonApiResource(type = "documents")
  @SuppressWarnings("deprecation")
  public record Document(
      @JsonApiId String id,
      @JsonApiAttribute @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String requiredMode,
      @JsonApiAttribute @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) @NotNull
          String notRequired,
      @JsonApiAttribute @Schema(required = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED)
          String conflicting,
      @JsonApiAttribute @Schema(required = true) String legacy,
      @JsonApiAttribute @Schema(requiredMode = Schema.RequiredMode.AUTO) @NotBlank
          String autoRequired) {}

  static Article article(String title, String body) {
    return new Article(
        "42",
        title,
        body,
        ResourceReference.ofId(UUID.fromString("11111111-1111-4111-8111-111111111111")),
        List.of());
  }

  static Book relatedBook() {
    var book = new Book();
    book.setId("7");
    book.setTitle("Book");
    return book;
  }

  @SpringBootConfiguration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @Import({Controller.class, Relationships.class, LocalErrors.class})
  @RestController
  static class App {
    @Bean
    JsonApi runtime(JsonMapper mapper) {
      var configured =
          mapper
              .rebuild()
              .addMixIn(Person.class, People.class)
              .addMixIn(Book.class, BookNames.class)
              .build();
      var runtimePolicy = policy().withMaxIncludeDepth(3).withMaxIncludedResources(3);
      return JsonApiJackson3.builder(configured).representationPolicy(runtimePolicy).build();
    }

    @Bean
    GroupedOpenApi publishing() {
      return GroupedOpenApi.builder()
          .group("publishing")
          .pathsToMatch("/articles", "/articles/**", "/ordinary")
          .build();
    }

    @Bean
    GroupedOpenApi reservedErrorComponent() {
      return GroupedOpenApi.builder()
          .group("reserved")
          .pathsToMatch("/reserved-error")
          .addOperationCustomizer(new ReservedErrorSchema())
          .build();
    }

    @Bean
    RepresentationPolicy policy() {
      return RepresentationPolicy.defaults()
          .withIncludePolicy(
              IncludePolicy.allowing(
                  Set.of(
                      RelationshipAllowance.of("articles", "author"),
                      RelationshipAllowance.of("people", "book"),
                      RelationshipAllowance.of("sections", "parent"),
                      RelationshipAllowance.of("sections", "lead"))))
          .withMaxIncludeDepth(2)
          .withMaxIncludedResources(2);
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    OperationCustomizer appExample() {
      return (op, handler) -> {
        if (handler.getMethod().getName().equals("customStatus")) {
          op.getResponses().get("200").setDescription("Article found");
        }
        if (handler.getMethod().getName().equals("customSuccessSchema")) {
          var response = op.getResponses().get("200");
          response.setDescription("Application-owned article schema");
          var media =
              response
                  .getContent()
                  .computeIfAbsent(
                      "application/json",
                      ignored -> new io.swagger.v3.oas.models.media.MediaType());
          media.setSchema(
              new io.swagger.v3.oas.models.media.Schema<>().$ref("#/components/schemas/Article"));
        }
        if (handler.getMethod().getName().equals("customRange")) {
          op.getResponses()
              .addApiResponse(
                  "2XX",
                  new io.swagger.v3.oas.models.responses.ApiResponse()
                      .description("Other successes"));
        }
        if (handler.getMethod().getName().equals("earlier")) {
          op.getResponses()
              .get("200")
              .getContent()
              .values()
              .iterator()
              .next()
              .addExamples("owned", new Example().value(Map.of("app", true)));
        }
        if (Set.of("customized", "customizedError").contains(handler.getMethod().getName())) {
          op.getResponses().put("422", errorResponse("Customized invalid", JsonApi.MEDIA_TYPE));
          op.getResponses().put("400", errorResponse("Bad Request", "*/*"));
        }
        return op;
      };
    }

    private static io.swagger.v3.oas.models.responses.ApiResponse errorResponse(
        String description, String mediaType) {
      var schema = new io.swagger.v3.oas.models.media.Schema<>();
      schema.set$ref("#/components/schemas/JsonApiErrorResponse");
      var media = new io.swagger.v3.oas.models.media.MediaType().schema(schema);
      return new io.swagger.v3.oas.models.responses.ApiResponse()
          .description(description)
          .content(new io.swagger.v3.oas.models.media.Content().addMediaType(mediaType, media));
    }

    @GetMapping("/ordinary")
    Article ordinary() {
      return article("News", "Draft");
    }
  }

  @RestController
  @JsonApiEndpoint
  static class LocalErrors {
    @GetMapping("/local-error")
    Article localError() {
      throw new IllegalStateException();
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @SuppressWarnings("unused") // Invoked by Spring MVC for the failing request.
    JsonApiErrorResponse badRequest() {
      return JsonApiErrorResponse.of(ErrorObject.ofTitle("Invalid article"));
    }
  }

  static final class ReservedErrorSchema implements GlobalOperationComponentsCustomizer, Ordered {
    @Override
    public int getOrder() {
      return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public io.swagger.v3.oas.models.Operation customize(
        io.swagger.v3.oas.models.Operation operation, HandlerMethod handler) {
      return operation;
    }

    @Override
    public io.swagger.v3.oas.models.Operation customize(
        io.swagger.v3.oas.models.Operation operation,
        io.swagger.v3.oas.models.Components components,
        HandlerMethod handler) {
      if (handler.getMethod().getName().equals("componentCollision")) {
        var collision = new io.swagger.v3.oas.models.media.Schema<>();
        collision.setType("object");
        collision.addProperty(
            "title", new io.swagger.v3.oas.models.media.StringSchema().maxLength(1));
        components.addSchemas("Article", collision);
      }
      if (components.getSchemas() == null
          || !components.getSchemas().containsKey("JsonApi.ErrorDocument")) {
        var schema = new io.swagger.v3.oas.models.media.Schema<>();
        schema.setType("object");
        schema.addProperty("unrelated", new io.swagger.v3.oas.models.media.StringSchema());
        components.addSchemas("JsonApi.ErrorDocument", schema);
      }
      operation
          .getResponses()
          .putIfAbsent(
              "418",
              new io.swagger.v3.oas.models.responses.ApiResponse()
                  .description("Reserved component")
                  .content(
                      new io.swagger.v3.oas.models.media.Content()
                          .addMediaType(
                              "application/json",
                              new io.swagger.v3.oas.models.media.MediaType()
                                  .schema(
                                      new io.swagger.v3.oas.models.media.Schema<>()
                                          .$ref("#/components/schemas/JsonApi.ErrorDocument")))));
      return operation;
    }
  }

  @RestController
  @JsonApiEndpoint
  static class Controller {
    @PostMapping("/articles")
    @ResponseStatus(HttpStatus.CREATED)
    @JsonApiEndpoint(allowClientGeneratedIds = false)
    Article create(@Valid @RequestBody NewArticle input) {
      return article(input.title(), null);
    }

    @PatchMapping("/articles/{id}")
    @JsonApiPatchTarget("articles")
    @Operation(
        description = "Edit an article",
        requestBody =
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                content =
                    @Content(
                        mediaType = JsonApi.MEDIA_TYPE,
                        examples =
                            @ExampleObject(
                                name = "edit",
                                value = "{\"data\":{\"type\":\"articles\",\"id\":\"42\"}}"))))
    @ApiResponse(responseCode = "409", description = "Identity conflict")
    Article patch(@Validated(Update.class) @RequestBody Changes changes) {
      return article(
          changes.headline() == null ? "News" : changes.headline(),
          changes.body() instanceof PatchPresence.Present<String>(var body) ? body : "Draft");
    }

    @GetMapping("/articles")
    JsonApiResponse<List<Article>> list() {
      return JsonApiResponse.of(List.of(article("News", "Draft")))
          .withMeta(Meta.of(Map.of("total", 1)))
          .withLinks(Links.ofLinks(Map.of("self", new Link.StringLink("/articles"))));
    }

    @GetMapping("/sections")
    Section section() {
      var author =
          new Person(
              UUID.fromString("11111111-1111-4111-8111-111111111111"),
              "Ada",
              ResourceReference.ofResource(relatedBook()));
      var lead = new Article("42", "News", null, ResourceReference.ofResource(author), List.of());
      return new Section(
          "2",
          ResourceReference.ofId("1"),
          ResourceReference.ofResource(lead),
          ResourceReference.ofId("7"));
    }

    @GetMapping("/books")
    Book book() {
      var book = new Book();
      book.setId("1");
      book.setTitle("News");
      return book;
    }

    @PostMapping("/books")
    Book createBook(@Validated(Create.class) @RequestBody Book book) {
      book.setId("1");
      return book;
    }

    @PatchMapping("/books/{id}")
    @JsonApiPatchTarget("books")
    Book edit(@Validated(Update.class) @RequestBody BookEdit edit) {
      var book = book();
      if (edit.title != null) book.setTitle(edit.title);
      return book;
    }

    @PatchMapping("/titles/{id}")
    @JsonApiPatchTarget("books")
    Book title(@Validated(Update.class) @RequestBody Book book) {
      return book;
    }

    @GetMapping("/denied")
    @ResponseStatus(HttpStatus.FORBIDDEN)
    JsonApiErrorResponse denied() {
      return JsonApiErrorResponse.of(ErrorObject.builder().code("PRIVATE").title("Private").build())
          .withMeta(Meta.of(Map.of("retry", false)));
    }

    @GetMapping("/format")
    Formatted formatted() {
      return new Formatted("1", 9, "News");
    }

    @PostMapping("/format")
    Formatted formatted(@Valid @RequestBody Formatted input) {
      return input;
    }

    @GetMapping("/unsupported")
    Opaque unsupported() {
      return new Opaque("1", null);
    }

    @PostMapping("/unsupported")
    Opaque unsupported(@RequestBody NewArticle input) {
      return new Opaque("1", null);
    }

    @PostMapping("/notes")
    @Operation(summary = "Create a note")
    ResponseEntity<Note> note(@Valid @RequestBody Note note, JsonApiRequestContext context) {
      return ResponseEntity.status(201).body(note);
    }

    @GetMapping("/notes")
    List<Note> notes(@JsonApiQueryParams Filter filter) {
      return List.of();
    }

    @GetMapping("/search")
    @Parameter(name = "page[size]", in = ParameterIn.QUERY, description = "Page size")
    Article search(@Valid @JsonApiQueryParams Search query) {
      return article(query.status() + " " + query.size(), String.join("|", query.tags()));
    }

    @GetMapping("/lookup")
    @Parameter(
        name = "filter[code]",
        in = ParameterIn.QUERY,
        schema = @Schema(type = "string", format = "sku"))
    Article lookup(@JsonApiQueryParams Lookup query) {
      return article(query.result, null);
    }

    @GetMapping("/maybe")
    JsonApiNullableResponse<Article> maybe() {
      return JsonApiNullableResponse.of(null);
    }

    @PatchMapping("/authors/{id}")
    @JsonApiPatchTarget("articles")
    Article author(@RequestBody ChangeAuthor change) {
      return article("News", "Draft");
    }

    @PostMapping("/manual")
    Article manual(
        @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "Manual") @RequestBody
            NewArticle request) {
      return article(request.title(), "Draft");
    }

    @GetMapping("/links")
    @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
    Article links() {
      return article("News", "Draft");
    }

    @DeleteMapping("/notes/{id}")
    ResponseEntity<Void> delete(@PathVariable("id") String id) {
      return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/fixed")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void fixed() {
      // No response body.
    }

    @DeleteMapping("/explicit")
    @ApiResponse(responseCode = "200", description = "Removed")
    ResponseEntity<Void> explicit() {
      return ResponseEntity.ok().build();
    }

    @GetMapping("/earlier")
    @ApiResponse(responseCode = "200", description = "Current article")
    @ApiResponse(
        responseCode = "422",
        description = "Invalid",
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                schema = @Schema(implementation = JsonApiErrorResponse.class)))
    ResponseEntity<Article> earlier() {
      return ResponseEntity.ok(article("News", "Draft"));
    }

    @GetMapping("/custom")
    @ApiResponse(
        responseCode = "200",
        description = "App",
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                schema = @Schema(type = "object", description = "Custom body"),
                examples = @ExampleObject(name = "mine", value = "{\"data\":null}")))
    Article custom() {
      return article("News", "Draft");
    }

    @GetMapping("/explicit-success")
    @ApiResponse(
        responseCode = "200",
        description = "Explicit article",
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                schema = @Schema(implementation = Article.class)))
    Article explicitSuccess() {
      return article("News", "Draft");
    }

    @GetMapping("/operation-success")
    @Operation(
        responses =
            @ApiResponse(
                responseCode = "200",
                description = "Operation article",
                content =
                    @Content(
                        mediaType = JsonApi.MEDIA_TYPE,
                        schema = @Schema(implementation = Article.class))))
    Article operationSuccess() {
      return article("News", "Draft");
    }

    @GetMapping("/operation-error")
    @Operation(
        responses =
            @ApiResponse(
                responseCode = "422",
                description = "Invalid article",
                content =
                    @Content(
                        mediaType = JsonApi.MEDIA_TYPE,
                        schema = @Schema(implementation = JsonApiErrorResponse.class))))
    ResponseEntity<Article> operationError() {
      return ResponseEntity.ok(article("News", "Draft"));
    }

    @GetMapping("/customized")
    ResponseEntity<Article> customized() {
      return ResponseEntity.ok(article("News", "Draft"));
    }

    @GetMapping("/custom-success-schema")
    Article customSuccessSchema() {
      return article("News", "Draft");
    }

    @GetMapping("/component-collision")
    Article componentCollision() {
      return article("News", "Draft");
    }

    @GetMapping("/described-error")
    @ApiResponse(responseCode = "400", description = "Invalid article")
    Article describedError() {
      throw new IllegalArgumentException();
    }

    @GetMapping("/customized-error")
    @ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
    JsonApiErrorResponse customizedError() {
      return JsonApiErrorResponse.of(ErrorObject.ofTitle("Invalid"));
    }

    @GetMapping("/custom-status")
    ResponseEntity<Article> customStatus() {
      return ResponseEntity.ok(article("News", "Draft"));
    }

    @GetMapping("/custom-range")
    ResponseEntity<Article> customRange() {
      return ResponseEntity.ok(article("News", "Draft"));
    }

    @PostMapping("/mixed")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
        content = {
          @Content(
              mediaType = "application/xml",
              schema = @Schema(implementation = NewArticle.class)),
          @Content(schema = @Schema(implementation = NewArticle.class)),
          @Content(
              mediaType = JsonApi.MEDIA_TYPE,
              examples = @ExampleObject(name = "input", value = "{}"))
        })
    @ApiResponse(
        responseCode = "200",
        content = {
          @Content(
              mediaType = "application/json",
              schema = @Schema(implementation = Article.class)),
          @Content(
              mediaType = JsonApi.MEDIA_TYPE,
              examples = @ExampleObject(name = "output", value = "{}"))
        })
    Article mixed(@RequestBody NewArticle input) {
      return article(input.title(), "Draft");
    }

    @PostMapping("/explicit-request")
    Article explicitRequest(
        @io.swagger.v3.oas.annotations.parameters.RequestBody(
                content =
                    @Content(
                        mediaType = JsonApi.MEDIA_TYPE,
                        schema = @Schema(implementation = NewArticle.class)))
            @RequestBody
            NewArticle input) {
      return article(input.title(), "Draft");
    }

    @PostMapping("/body-schema")
    Article bodySchema(@Schema(implementation = NewArticle.class) @RequestBody NewArticle input) {
      return article(input.title(), "Draft");
    }

    @PostMapping("/operation-request")
    @Operation(
        requestBody =
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                content =
                    @Content(
                        mediaType = JsonApi.MEDIA_TYPE,
                        schema = @Schema(implementation = NewArticle.class))))
    Article operationRequest(@Valid @RequestBody NewArticle input) {
      return article(input.title(), "Draft");
    }

    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.CREATED)
    Document createDocument(@Valid @RequestBody Document input) {
      return input;
    }

    @GetMapping("/reserved-error")
    Article reservedError() {
      return article("News", "Draft");
    }
  }

  @RestController
  @JsonApiEndpoint(primaryDataContext = PrimaryDataContext.RELATIONSHIP)
  static class Relationships {
    @GetMapping("/unavailable")
    ResponseEntity<JsonApiErrorResponse> unavailable() {
      return ResponseEntity.status(503)
          .body(JsonApiErrorResponse.of(ErrorObject.ofTitle("Unavailable")));
    }

    @GetMapping("/author")
    ResourceIdentifier author() {
      return ResourceIdentifier.of("people", "1");
    }

    @PatchMapping("/author")
    JsonApiToOneRelationship replace(@RequestBody JsonApiToOneRelationship author) {
      return author;
    }

    @GetMapping("/editors")
    List<ResourceIdentifier> editors() {
      return List.of();
    }

    @RequestMapping(
        path = "/editors",
        method = {RequestMethod.PATCH, RequestMethod.POST, RequestMethod.DELETE})
    ResponseEntity<List<ResourceIdentifier>> edit(@RequestBody List<ResourceIdentifier> editors) {
      return ResponseEntity.ok(editors);
    }

    @PostMapping("/followers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void follow(@RequestBody List<ResourceIdentifier> followers) {
      // This fixture verifies linkage binding with a 204 response and no response body.
    }
  }

  @Value("${local.server.port}")
  int port;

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
    for (var schema : document.findValues("schema")) assertEquals(List.of(), meta.validate(schema));
    for (var schema : document.at("/components/schemas"))
      assertEquals(List.of(), meta.validate(schema));
    for (var ref : document.findValues("$ref")) {
      var target = ref.asString();
      assertTrue(
          target.startsWith("#/") && !document.at(target.substring(1)).isMissingNode(), target);
    }
  }

  private void checkPayload(String path, JsonNode body, boolean valid) {
    var schema = spec.at(path + "/content/application~1vnd.api+json/schema");
    if (schema.has("$ref")) schema = spec.at(schema.path("$ref").asString().substring(1));
    assertTrue(schema.isObject(), path);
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
  }

  JsonNode exchange(String method, String path, String body, int expected) throws Exception {
    String media =
        path.startsWith("/ordinary") || path.startsWith("/v3")
            ? "application/json"
            : JsonApi.MEDIA_TYPE;
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Accept", expected == 406 ? "text/plain" : media);
    if (body != null)
      request
          .header("Content-Type", expected == 415 ? "application/json" : media)
          .method(method, HttpRequest.BodyPublishers.ofString(body));
    else request.method(method, HttpRequest.BodyPublishers.noBody());
    var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(expected, response.statusCode(), response.body());
    if (expected == 204) {
      assertTrue(response.body().isEmpty());
      return mapper.nullNode();
    }
    assertTrue(response.headers().firstValue("content-type").orElseThrow().startsWith(media));
    return mapper.readTree(response.body());
  }

  JsonNode payload(String path) {
    return spec.at(path + "/content/application~1vnd.api+json/schema/properties/data");
  }

  @Test
  void namedGroupUsesTheSameConfiguredRuntime() throws Exception {
    var group = exchange("GET", "/v3/api-docs/publishing", null, 200);
    validateOpenApi(group);
    var content = "/paths/~1articles/get/responses/200/content";
    assertEquals(spec.at(content), group.at(content));
    var resource = content + "/application~1vnd.api+json/schema/properties/data/items";
    assertEquals(
        "people",
        group
            .at(
                resource
                    + "/properties/relationships/properties/author/properties/data/properties/type/enum/0")
            .asString());
    assertEquals(
        spec.at("/paths/~1articles~1{id}/patch/requestBody"),
        group.at("/paths/~1articles~1{id}/patch/requestBody"));
    assertFalse(group.at("/paths/~1ordinary").isMissingNode());
    assertTrue(group.at("/paths/~1notes").isMissingNode());
  }

  @Test
  void create() throws Exception {
    var input = payload("/paths/~1articles/post/requestBody");
    assertEquals("title", input.at("/properties/attributes/required/0").asString());
    assertEquals(200, input.at("/properties/attributes/properties/title/maxLength").asInt());
    assertEquals(7, input.at("/properties/attributes/properties/rating/maximum").asInt());
    assertTrue(payload("/paths/~1articles/post/responses/201").isObject());
    for (String attrs :
        List.of(
            "{}",
            "{\"title\":\"  \"}",
            "{\"title\":\"A\",\"rating\":8}",
            "{\"title\":\"A\",\"code\":\"aa\"}"))
      exchange(
          "POST",
          "/articles",
          "{\"data\":{\"type\":\"articles\",\"attributes\":" + attrs + "}}",
          400);
    exchange(
        "POST",
        "/articles",
        "{\"data\":{\"type\":\"articles\",\"attributes\":{\"title\":\"Hello\",\"rating\":3,\"code\":\"ABC\"}}}",
        201);
    exchange(
        "POST",
        "/articles",
        "{\"data\":{\"type\":\"articles\",\"id\":\"42\",\"attributes\":{\"title\":\"Hi\"}}}",
        403);
  }

  @Test
  void patch() throws Exception {
    var patch = spec.at("/paths/~1articles~1{id}/patch");
    assertEquals("Edit an article", patch.path("description").asString());
    assertEquals("Identity conflict", patch.at("/responses/409/description").asString());
    assertEquals(
        "42",
        patch
            .at("/requestBody/content/application~1vnd.api+json/examples/edit/value/data/id")
            .asString());
    assertTrue(payload("/paths/~1articles~1{id}/patch/responses/200").isObject());
    var attrs = payload("/paths/~1articles~1{id}/patch/requestBody").at("/properties/attributes");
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
    for (String attrs : List.of("{}", "{\"title\":\"Book\",\"summary\":\"Hi\"}"))
      exchange("PATCH", "/books/1", prefix + attrs + "}}", 200);
    for (String attrs : List.of("{\"title\":null}", "{\"summary\":null}", "{\"title\":\"Title\"}"))
      exchange("PATCH", "/books/1", prefix + attrs + "}}", 400);
  }

  @Test
  void listAndOrdinary() throws Exception {
    var response = exchange("GET", "/articles", null, 200);
    checkPayload("/paths/~1articles/get/responses/200", response, true);
    assertEquals(1, response.at("/meta/total").asInt());
    assertEquals("people", response.at("/data/0/relationships/author/data/type").asString());
    var list = payload("/paths/~1articles/get/responses/200");
    assertEquals("array", list.path("type").asString());
    assertFalse(
        list.at(
                "/items/properties/relationships/properties/author/properties/data/additionalProperties")
            .asBoolean(true));
    var flat = exchange("GET", "/ordinary", null, 200);
    assertEquals("News", flat.path("title").asString());
    assertFalse(flat.has("data"));
    assertTrue(spec.at("/components/schemas/Article/properties/title").isObject());
    assertFalse(spec.at("/components/schemas/Article/properties").has("attributes"));
    assertEquals(
        "#/components/schemas/Article",
        spec.at("/paths/~1ordinary/get/responses/200/content/*~1*/schema/$ref").asString());
  }

  @Test
  void customRuntimePolicyCanDifferFromOpenApiSchema() throws Exception {
    var response = exchange("GET", "/sections?include=lead.author", null, 200);
    checkPayload("/paths/~1sections/get/responses/200", response, true);
    assertEquals(2, response.path("included").size());
    // The custom runtime allows a third include level; the independent policy bean does not.
    var nested = exchange("GET", "/sections?include=lead.author.book", null, 200);
    assertEquals(3, nested.path("included").size());
    assertEquals(
        List.of("articles", "books", "people"),
        nested
            .path("included")
            .valueStream()
            .map(item -> item.path("type").asText())
            .sorted()
            .toList());
    assertEquals(List.of("articles", "people", "sections"), includedTypes("sections"));
    assertEquals(List.of("books", "people"), includedTypes("articles"));
    exchange("GET", "/sections?include=book", null, 400);
  }

  private List<String> includedTypes(String resource) {
    var included =
        spec.at(
            "/paths/~1"
                + resource
                + "/get/responses/200/content/application~1vnd.api+json/schema/properties/included");
    assertEquals(2, included.path("maxItems").asInt());
    return included
        .at("/items/oneOf")
        .valueStream()
        .map(choice -> choice.at("/properties/type/enum/0").asString())
        .sorted()
        .toList();
  }

  @Test
  void linkage() throws Exception {
    var one = payload("/paths/~1author/get/responses/200");
    assertEquals("object", one.path("type").asString());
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
    assertEquals("string", many.at("/items/properties/id/type").asString());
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
    assertFalse(item.has("additionalMembers"));
    assertFalse(errors.at("/properties").has("envelope"));
    for (String path :
        List.of(
            "articles/post/responses/403",
            "articles/post/responses/415",
            "articles~1{id}/patch/responses/409",
            "books~1{id}/patch/responses/409",
            "editors/patch/responses/400",
            "author/get/responses/406",
            "denied/get/responses/403",
            "unavailable/get/responses/default"))
      assertEquals(
          "#/components/schemas/JsonApi.ErrorDocument",
          spec.at("/paths/~1" + path + "/content/application~1vnd.api+json/schema/$ref").asString(),
          path);
    assertFalse(spec.at("/paths/~1books/post/responses").has("403"));
    assertFalse(spec.at("/paths/~1editors/patch/responses").has("409"));
    assertFalse(spec.at("/paths/~1denied/get/responses").has("200"));
    assertFalse(spec.at("/paths/~1unavailable/get/responses").has("503"));
    assertEquals(1, spec.at("/paths/~1ordinary/get/responses").size());
    assertEquals("PRIVATE", exchange("GET", "/denied", null, 403).at("/errors/0/code").asString());
    exchange("GET", "/unavailable", null, 503);
    exchange("GET", "/author", null, 406);
    exchange("POST", "/articles", "{}", 415);
    var conflict =
        exchange("PATCH", "/articles/42", "{\"data\":{\"type\":\"articles\",\"id\":\"43\"}}", 409);
    assertEquals("409", conflict.at("/errors/0/status").asString());
  }

  @Test
  void overridesAndGaps() throws Exception {
    var fallback = spec.at("/paths/~1unsupported/post/requestBody/content");
    assertTrue(fallback.has("application/json"));
    assertFalse(fallback.has(JsonApi.MEDIA_TYPE));
    assertEquals(
        "#/components/schemas/NewArticle",
        fallback.at("/application~1json/schema/$ref").asString());
    assertTrue(
        spec.at("/paths/~1unsupported/get/responses/200/content/*~1*/schema/$ref").isString());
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
    assertEquals(
        "9", exchange("GET", "/format", null, 200).at("/data/attributes/count").asString());
    assertTrue(
        payload("/paths/~1format/get/responses/200")
            .at("/properties/attributes/properties/count")
            .isEmpty());
    assertTrue(
        spec.at(
                "/paths/~1earlier/get/responses/200/content/application~1vnd.api+json/examples/owned/value/app")
            .asBoolean());
    assertTrue(payload("/paths/~1earlier/get/responses/200").isObject());
    assertEquals(
        "Current article", spec.at("/paths/~1earlier/get/responses/200/description").asString());
    var custom = spec.at("/paths/~1custom/get/responses/200/content/application~1vnd.api+json");
    assertEquals("Custom body", custom.at("/schema/description").asString());
    assertTrue(custom.at("/examples/mine/value/data").isNull());
    assertEquals(
        "#/components/schemas/JsonApiErrorResponse",
        spec.at("/paths/~1earlier/get/responses/422/content/application~1vnd.api+json/schema/$ref")
            .asText());
  }

  @Test
  void explicitSchemasAndRequiredMode() {
    var customSuccess = spec.at("/paths/~1custom-success-schema/get/responses/200");
    assertEquals("Application-owned article schema", customSuccess.path("description").asString());
    assertEquals(
        "#/components/schemas/Article",
        customSuccess.at("/content/application~1json/schema/$ref").asString());
    assertFalse(customSuccess.at("/content").has(JsonApi.MEDIA_TYPE));

    var collision = payload("/paths/~1component-collision/get/responses/200");
    assertFalse(
        collision.at("/properties/attributes/properties/title/maxLength").isNumber(),
        collision::toString);

    var describedError = spec.at("/paths/~1described-error/get/responses/400");
    assertEquals("Invalid article", describedError.path("description").asString());
    assertEquals(
        "#/components/schemas/JsonApi.ErrorDocument",
        describedError.at("/content/application~1vnd.api+json/schema/$ref").asString());
    for (String path : List.of("explicit-success", "operation-success"))
      assertEquals(
          "#/components/schemas/Article",
          spec.at(
                  "/paths/~1"
                      + path
                      + "/get/responses/200/content/application~1vnd.api+json/schema/$ref")
              .asString(),
          path);
    assertEquals(
        "#/components/schemas/NewArticle",
        spec.at(
                "/paths/~1explicit-request/post/requestBody/content/application~1vnd.api+json/schema/$ref")
            .asString());
    assertEquals(
        "#/components/schemas/NewArticle",
        spec.at(
                "/paths/~1operation-request/post/requestBody/content/application~1vnd.api+json/schema/$ref")
            .asString());
    assertEquals(
        "#/components/schemas/JsonApiErrorResponse",
        spec.at(
                "/paths/~1operation-error/get/responses/422/content/application~1vnd.api+json/schema/$ref")
            .asString());
    for (String endpoint : List.of("customized", "customized-error")) {
      var error = spec.at("/paths/~1" + endpoint + "/get/responses/422");
      assertEquals("Customized invalid", error.path("description").asString());
      assertEquals(
          "#/components/schemas/JsonApiErrorResponse",
          error.at("/content/application~1vnd.api+json/schema/$ref").asString());
      assertEquals(
          "#/components/schemas/JsonApiErrorResponse",
          spec.at("/paths/~1" + endpoint + "/get/responses/400/content/*~1*/schema/$ref")
              .asString());
    }
    var required =
        payload("/paths/~1documents/post/requestBody").at("/properties/attributes/required");
    assertEquals(
        List.of("autoRequired", "legacy", "requiredMode"),
        required.valueStream().map(JsonNode::asString).sorted().toList());
  }

  @Test
  void mixedMediaOverridesAreIndependent() {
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
  void applicationStatusesSurviveDynamicResponses() {
    var responses = spec.at("/paths/~1custom-status/get/responses");
    assertEquals("Article found", responses.at("/200/description").asString());
    assertFalse(responses.has("2XX"));
    assertEquals(
        "#/components/schemas/Article", responses.at("/200/content/*~1*/schema/$ref").asString());
    assertEquals(
        "Other successes",
        spec.at("/paths/~1custom-range/get/responses/2XX/description").asString());
  }

  @Test
  void localExceptionHandlerResponse() throws Exception {
    var body = exchange("GET", "/local-error", null, 400);
    assertEquals("Invalid article", body.at("/errors/0/title").asString());
    var response = spec.at("/paths/~1local-error/get/responses/400");
    assertEquals(
        "#/components/schemas/JsonApi.ErrorDocument",
        response.at("/content/application~1vnd.api+json/schema/$ref").asString(),
        response::toString);
    checkPayload("/paths/~1local-error/get/responses/400", body, true);
  }

  @Test
  void reservedErrorComponentIsPreserved() throws Exception {
    var group = exchange("GET", "/v3/api-docs/reserved", null, 200);
    validateOpenApi(group);
    var reserved = group.at("/components/schemas/JsonApi.ErrorDocument");
    assertEquals("string", reserved.at("/properties/unrelated/type").asString());
    assertTrue(reserved.at("/properties/errors").isMissingNode());
    var ref =
        group
            .at(
                "/paths/~1reserved-error/get/responses/400/content/application~1vnd.api+json/schema/$ref")
            .asString();
    assertNotEquals("#/components/schemas/JsonApi.ErrorDocument", ref);
    var name = ref.substring("#/components/schemas/".length());
    assertTrue(group.at("/components/schemas/" + name + "/properties/errors").isObject());
  }

  @Test
  void queryAndDynamicStatus() throws Exception {
    var create = spec.at("/paths/~1notes/post");
    assertEquals("Create a note", create.path("summary").asString());
    assertFalse(create.has("parameters"));
    assertTrue(create.at("/responses/2XX").isObject());
    var note = payload("/paths/~1notes/post/requestBody");
    assertTrue(note.at("/properties/id").isObject());
    assertFalse(note.path("required").toString().contains("id"));
    assertEquals("[\"email\",\"subject\"]", note.at("/properties/attributes/required").toString());
    var fields = note.at("/properties/attributes/properties");
    assertEquals(2, fields.at("/subject/minLength").asInt());
    assertTrue(fields.at("/state/anyOf").isArray());
    assertEquals(15, fields.at("/alias/maxLength").asInt());
    assertEquals("custom", fields.at("/alias/example").asString());
    assertFalse(fields.path("tag").has("pattern"));
    assertFalse(spec.at("/paths/~1notes/get").has("parameters"));
    var request =
        "{\"data\":{\"type\":\"notes\",\"id\":\"n1\",\"attributes\":{\"subject\":\"Hi\",\"tag\":\"X\",\"email\":\"a@b.net\",\"alias\":\"custom\"}}}";
    exchange("POST", "/notes", request, 201);
    exchange("POST", "/notes", request.replace("a@b.net", "invalid"), 400);
    exchange("GET", "/notes", null, 200);
  }

  @Test
  void queryBindings() throws Exception {
    var inputs = new LinkedHashMap<String, JsonNode>();
    for (var item : spec.at("/paths/~1search/get/parameters"))
      assertNull(inputs.put(item.path("name").asString(), item));
    assertEquals(Set.of("filter[status]", "page[size]", "filter[tag]"), inputs.keySet());
    assertEquals(
        "[\"DRAFT\",\"PUBLISHED\"]", inputs.get("filter[status]").at("/schema/enum").toString());
    var size = inputs.get("page[size]");
    assertEquals("Page size", size.path("description").asString());
    assertEquals(1, size.at("/schema/minimum").asInt());
    assertEquals(20, size.at("/schema/maximum").asInt());
    var tags = inputs.get("filter[tag]");
    assertEquals("form", tags.path("style").asString());
    assertTrue(tags.path("explode").asBoolean());
    assertEquals("string", tags.at("/schema/items/type").asString());
    assertEquals(3, tags.at("/schema/maxItems").asInt());
    var search =
        "/search?filter%5Bstatus%5D=DRAFT&page%5Bsize%5D=3"
            + "&filter%5Btag%5D=a&filter%5Btag%5D=b&filter%5Btag%5D=c";
    var result = exchange("GET", search, null, 200);
    assertEquals("DRAFT 3", result.at("/data/attributes/title").asString());
    assertEquals("a|b|c", result.at("/data/attributes/body").asString());
    exchange("GET", "/search?page%5Bsize%5D=21", null, 400);
    exchange("GET", "/search?filter%5Btag%5D=", null, 400);
    exchange("GET", search + "&filter%5Btag%5D=d", null, 400);
    var lookup = spec.at("/paths/~1lookup/get/parameters");
    assertEquals(2, lookup.size());
    assertEquals("sku", lookup.at("/0/schema/format").asString());
    assertEquals("page[number]", lookup.at("/1/name").asString());
    var response = exchange("GET", "/lookup?filter%5Bcode%5D=test&page%5Bnumber%5D=2", null, 200);
    assertEquals("test 2", response.at("/data/attributes/title").asString());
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
  void boundaries() throws Exception {
    assertEquals("Manual", spec.at("/paths/~1manual/post/requestBody/description").asString());
    assertEquals(
        "#/components/schemas/Article",
        spec.at("/paths/~1links/get/responses/200/content/*~1*/schema/$ref").asString());
    assertTrue(
        payload("/paths/~1maybe/get/responses/200").path("type").toString().contains("null"));
    assertTrue(exchange("GET", "/maybe", null, 200).path("data").isNull());
    var change = payload("/paths/~1authors~1{id}/patch/requestBody");
    assertTrue(change.at("/properties/relationships/properties/author/not").isObject());
    assertTrue(change.at("/properties/attributes/additionalProperties").isBoolean());
  }
}
