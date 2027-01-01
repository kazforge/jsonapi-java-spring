package com.kazforge.jsonapi.spring.springdoc;

import com.fasterxml.jackson.annotation.*;
import com.kazforge.jsonapi.annotation.*;
import com.kazforge.jsonapi.api.JsonApi;
import com.kazforge.jsonapi.core.model.*;
import com.kazforge.jsonapi.core.validation.PrimaryDataContext;
import com.kazforge.jsonapi.jackson3.JsonApiJackson3;
import com.kazforge.jsonapi.mapping.ResourceDecoration;
import com.kazforge.jsonapi.mapping.ResourceDecoratorRegistry;
import com.kazforge.jsonapi.mapping.ResourceReference;
import com.kazforge.jsonapi.patch.PatchPresence;
import com.kazforge.jsonapi.query.JsonApiQuery;
import com.kazforge.jsonapi.representation.*;
import com.kazforge.jsonapi.spring.webmvc.*;
import com.kazforge.jsonapi.spring.webmvc.document.*;
import com.kazforge.jsonapi.spring.webmvc.error.JsonApiErrorResponse;
import com.kazforge.jsonapi.spring.webmvc.request.*;
import io.swagger.v3.core.util.ModelCopy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter.StyleEnum;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import jakarta.validation.groups.ConvertGroup;
import jakarta.validation.groups.Default;
import java.time.LocalDate;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.json.JsonMapper;

@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
@RestController
class SpringdocTestApplication {
  interface Create {}

  interface Update {}

  interface Publish extends Create {}

  static class Editorial {
    @JsonApiResource(type = "editorial-cards")
    public record Card(
        @JsonApiId String id,
        @JsonApiAttribute String headline,
        @JsonApiAttribute String summary) {}
  }

  static class Directory {
    static final UUID UNLISTED = new UUID(0, 0);

    @JsonApiResource(type = "directory-cards")
    public record Card(
        @JsonApiId @Schema(description = "Directory key", example = "unlisted") UUID key,
        @JsonApiAttribute String phone) {}
  }

  @JsonApiResource(type = "people")
  interface People {}

  @JsonApiResource(type = "contributors")
  public record Person(
      @JsonApiId
          @Schema(
              description = "Contributor ID",
              format = "uuid",
              example = "11111111-1111-4111-8111-111111111111")
          UUID id,
      @JsonApiAttribute String name,
      @JsonApiRelationship ResourceReference<Book, String> book) {}

  @JsonApiResource(type = "articles")
  public record Article(
      @JsonApiId String id,
      @JsonApiAttribute @Schema(type = "string") String title,
      @JsonApiAttribute @Nullable String body,
      @JsonApiRelationship ResourceReference<Person, UUID> author,
      @JsonApiRelationship List<ResourceReference<Person, UUID>> reviewers) {}

  public record Contact(@NotNull(groups = Create.class) String phone, @NotNull String email) {}

  public static class AliasedContact {
    private @Nullable Contact contact;

    @JsonProperty(value = "read-contact", access = JsonProperty.Access.READ_ONLY)
    @Valid
    @ConvertGroup(from = Create.class, to = Default.class)
    public @Nullable Contact getContact() {
      return contact;
    }

    @JsonProperty(value = "write-contact", access = JsonProperty.Access.WRITE_ONLY)
    public void setContact(@Nullable Contact contact) {
      this.contact = contact;
    }
  }

  public record ContactList(
      List<@Size(min = 1) List<@Min(value = 1, groups = Create.class) Integer>> matrix,
      List<
              @Valid @ConvertGroup(from = Create.class, to = Update.class) Map<
                  @Valid LocalDate,
                  @Valid @ConvertGroup(from = Update.class, to = Default.class) Contact>>
          scheduled,
      List<@Valid List<Contact>> uncheckedBatches,
      Contact unchecked,
      @Valid Contact checked,
      @Valid @ConvertGroup(from = Create.class, to = Default.class) Contact converted) {}

  @JsonApiResource(type = "contacts")
  public record ContactDetails(
      @JsonApiId String id,
      @JsonApiAttribute @ArraySchema(schema = @Schema(description = "Contact score"))
          List<@Min(1) @Max(value = 10, groups = Create.class) Integer> scores,
      @JsonApiAttribute List<@Size(min = 2, max = 2, groups = Create.class) String> labels,
      @JsonApiAttribute List<@Valid Contact> recipients,
      @JsonApiAttribute List<List<@Valid Contact>> batches,
      @JsonApiAttribute @Valid ContactList contacts,
      @JsonApiAttribute @Valid Contact contact,
      @JsonApiAttribute @Valid @ConvertGroup(from = Create.class, to = Default.class)
          Contact backup,
      @JsonApiAttribute @Valid AliasedContact aliased,
      @JsonApiAttribute @Schema(ref = "#/components/schemas/Contact") Contact preferred,
      @JsonApiAttribute Map<@Valid LocalDate, Contact> archive,
      @JsonApiAttribute
          Map<
                  @Valid @ConvertGroup(from = Create.class, to = Default.class) LocalDate,
                  @Valid @ConvertGroup(from = Create.class, to = Publish.class) Contact>
              calendar) {}

  @Schema(name = "TreeNode")
  public record Node(@Min(1) int score, List<Node> children) {}

  public record Tree(Node root) {}

  @JsonApiResource(type = "trees")
  public record Forest(
      @JsonApiId String id,
      @JsonApiAttribute Node root,
      @JsonApiAttribute Tree tree,
      @JsonApiAttribute @JsonProperty(access = JsonProperty.Access.READ_ONLY)
          List<@Min(1) Integer> heights) {}

  public record Region(String code) {}

  public static class Address {
    public Region region = new Region("DE");
    public String street = "Old";

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    public @Nullable String instructions;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    public @Nullable List<@Positive Integer> codes;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    public @Nullable List<List<@Min(1) Integer>> matrix;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    public @Nullable List<@Size(min = 2, max = 2) String> initials;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    public @Nullable List<@Pattern(regexp = "[a-z]+", flags = Pattern.Flag.CASE_INSENSITIVE) String>
        aliases;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @ArraySchema(schema = @Schema(type = "integer", minimum = "0"))
    public @Nullable List<@Positive Integer> ratings;

    @JsonProperty("post-code")
    @Min(1)
    public int postalCode;
  }

  @JsonApiResource(type = "deliveries")
  public record Delivery(
      @JsonApiId String id,
      @JsonApiAttribute @Valid Address destination,
      @JsonApiAttribute List<Address> stops,
      @JsonApiAttribute @Size(max = 2) Map<String, Address> alternatives) {}

  public record AddressEdit(
      PatchPresence<@NotNull Object> details,
      PatchPresence<List<@Min(10) Integer>> weights,
      PatchPresence<@Size(max = 5) String> street,
      @JsonProperty("post-code") PatchPresence<@NotNull String> postalCode,
      @Schema(types = "string", maxLength = 10) PatchPresence<@NotBlank String> label) {}

  @JsonApiResource(type = "deliveries")
  public record DeliveryChanges(
      @JsonApiId String id,
      @JsonApiAttribute @Valid @Nullable AddressEdit address,
      @JsonApiAttribute PatchPresence<List<Address>> stops,
      @JsonApiAttribute PatchPresence<List<List<@Min(1) Integer>>> matrix,
      @JsonApiAttribute PatchPresence<List<@Min(10) @Min(2) @Max(20) @Max(30) Integer>> weights,
      @JsonApiAttribute
          PatchPresence<List<@Positive @Max(value = 0, groups = Create.class) Integer>> scores,
      @JsonApiAttribute @ArraySchema(schema = @Schema(type = "integer", minimum = "0"))
          PatchPresence<List<@Positive Integer>> ratings,
      @JsonApiAttribute
          PatchPresence<
                  List<@Pattern(regexp = "[a-z]+", flags = Pattern.Flag.CASE_INSENSITIVE) String>>
              labels,
      @JsonApiAttribute @Schema(type = "array") @ArraySchema(schema = @Schema(description = "Rank"))
          PatchPresence<List<@Positive Integer>> ranks) {}

  @JsonApiResource(type = "sections")
  public record Section(
      @JsonApiId String id,
      @JsonApiRelationship @Schema(hidden = true) ResourceReference<Section, String> parent,
      @JsonApiRelationship Article lead,
      @JsonApiRelationship List<Editorial.Card> cards,
      @JsonApiRelationship ResourceReference<Opaque, String> draft,
      @JsonApiRelationship Book book) {}

  @JsonApiResource(type = "articles")
  public record NewArticle(
      @JsonApiId @Schema(implementation = Long.class, description = "Client ID", example = "5")
          @Nullable String key,
      @JsonApiAttribute @NotBlank @Size(max = 200) String title,
      @JsonApiAttribute @Min(1) @Max(7) @Nullable Integer rating,
      @JsonApiAttribute
          @Pattern(regexp = "[A-Z]+")
          @Pattern(regexp = "\\A[A-Z]+\\z")
          @Pattern(regexp = "\\S+")
          @Pattern(regexp = "[^\\s]+")
          @Pattern(regexp = "[A-Z]++")
          @Pattern(regexp = "[A-Z]{1,}+")
          @Nullable String code,
      @JsonApiRelationship @NotNull(groups = Create.class)
          ResourceReference.ById<Person, UUID> author) {}

  @JsonApiResource(type = "articles")
  public record Changes(
      @JsonApiId
          @JsonProperty("article-number")
          @Schema(type = "integer", description = "Article number", example = "42")
          Long number,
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
    @Schema(description = "Count as text", example = "9")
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
  public record Opaque(
      @JsonApiId @Schema(description = "Draft ID") String id,
      @JsonApiRelationship @Nullable ResourceIdentifier editor) {}

  @JsonApiResource(type = "books")
  public static class Book {
    @JsonApiAttribute @Valid public Contact @Nullable [] authors;

    @JsonApiAttribute
    @Valid
    @ConvertGroup(from = Create.class, to = Default.class)
    public Contact @Nullable [] editors;

    private @Nullable String id;
    private @Nullable String title;

    @JsonApiId
    @Schema(
        types = {"integer"},
        description = "Book number",
        examples = {"1", "7"})
    public @Nullable String getId() {
      return id;
    }

    public void setId(String id) {
      this.id = id;
    }

    @JsonApiAttribute
    @NotBlank(groups = Create.class)
    @Size(max = 10, groups = Create.class)
    @Pattern(regexp = "[A-Za-z]+", groups = Create.class)
    public @Nullable String getTitle() {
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

  @JsonApiResource(type = "articles")
  public static final class InputOnlyChanges {
    @JsonApiId private final String id;

    private final @Nullable String note;
    private @Nullable String headline;
    private @Nullable List<@Size(max = 3) String> tags;
    private PatchPresence<@Size(max = 5) String> body = PatchPresence.omitted();

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @JsonApiAttribute
    @Schema(description = "Write-only token", example = "secret")
    private @Nullable String token;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @JsonApiAttribute
    @ArraySchema(schema = @Schema(type = "integer", minimum = "0"))
    private @Nullable List<@Positive Integer> ranks;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonApiAttribute
    private @Nullable String computed;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonApiAttribute
    public PatchPresence<String> getRevision() {
      return PatchPresence.omitted();
    }

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonApiRelationship
    public PatchPresence<ResourceReference.ById<Person, UUID>> getAuthor() {
      return PatchPresence.omitted();
    }

    @JsonApiRelationship
    public PatchPresence<ResourceReference.ById<Person, UUID>> editor = PatchPresence.omitted();

    @JsonCreator
    public InputOnlyChanges(
        @JsonProperty("id") String id,
        @JsonProperty("note")
            @JsonApiAttribute
            @Schema(description = "Editorial note", example = "Draft")
            @Nullable String note) {
      this.id = id;
      this.note = note;
    }

    @JsonProperty("headline")
    @JsonApiAttribute
    @Schema(description = "Short title", example = "News")
    public void setHeadline(@Nullable String headline) {
      this.headline = headline;
    }

    @JsonProperty("tags")
    @JsonApiAttribute
    public void setTags(@Nullable List<@Size(max = 3) String> tags) {
      this.tags = tags;
    }

    @JsonProperty("body")
    @JsonApiAttribute
    public void setBody(PatchPresence<@Size(max = 5) String> body) {
      this.body = body;
    }

    public String getId() {
      return id;
    }

    public PatchPresence<String> body() {
      return body;
    }

    public @Nullable String getComputed() {
      return computed;
    }
  }

  @JsonApiResource(type = "articles")
  public static final class DraftArticle {
    @JsonApiId private @Nullable String id;

    @JsonApiAttribute private @Nullable String title;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @JsonApiAttribute
    private @Nullable String token;

    public @Nullable String getId() {
      return id;
    }

    public void setId(@Nullable String id) {
      this.id = id;
    }

    public @Nullable String getTitle() {
      return title;
    }

    public void setTitle(@Nullable String title) {
      this.title = title;
    }

    public @Nullable String getToken() {
      return token;
    }

    public void setToken(@Nullable String token) {
      this.token = token;
    }
  }

  enum State {
    DRAFT,
    PUBLISHED
  }

  public record Filter(JsonApiQuery requested) {}

  public record Search(
      @BindParam("filter[status]") @NotNull State status,
      @BindParam("page[size]") @Min(1) @Max(20) Integer size,
      @BindParam("filter[tag]") @Size(max = 3) @Size(max = 5)
          List<@NotBlank @Pattern(regexp = "\\S+") String> tags,
      JsonApiQuery requested) {}

  @Schema(name = "JsonApi.ErrorDocument", enumAsRef = true)
  enum Visibility {
    PUBLIC,
    PRIVATE
  }

  public static final class Lookup {
    final String result;

    public Lookup(
        @BindParam("filter[code]") String code,
        @BindParam("page[number]") Integer page,
        @BindParam("filter[visibility]") Visibility visibility) {
      this.result = code + " " + page + " " + visibility;
    }
  }

  @JsonApiResource(type = "notes")
  public record Note(
      @JsonApiId String id,
      @JsonApiAttribute @NotEmpty @Size(min = 2, max = 2) @Pattern(regexp = ".+") String subject,
      @JsonApiAttribute @NotNull @Email String email,
      @JsonApiAttribute @Nullable State state,
      @JsonApiAttribute @Pattern(regexp = "x", flags = Pattern.Flag.CASE_INSENSITIVE) String tag,
      @JsonApiAttribute
          @Pattern(regexp = "\\A[a-z]+\\z")
          @Schema(
              description = "App policy",
              pattern = "^[a-z]+$",
              maxLength = 15,
              example = "custom")
          String alias) {}

  @JsonApiResource(type = "articles")
  public record ChangeAuthor(
      @JsonApiId String id,
      @JsonApiRelationship PatchPresence<ResourceReference.ById<Person, UUID>> author,
      @JsonApiRelationship
          PatchPresence<
                  @NotEmpty @Size(max = 2) @Size(min = 4, groups = Create.class) List<
                      ResourceReference.ById<Person, UUID>>>
              reviewers) {}

  @JsonApiResource(type = "articles")
  public record Assignment(
      @JsonApiRelationship @NotNull @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
          ResourceReference.ById<Person, UUID> author,
      @JsonApiRelationship @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
          ResourceReference.ById<Person, UUID> editor) {}

  @JsonApiResource(type = "documents")
  @SuppressWarnings("deprecation")
  public record Document(
      @JsonApiId String id,
      @JsonApiAttribute @Schema(hidden = true) @NotNull String hidden,
      @JsonApiRelationship @Schema(hidden = true) @NotNull
          ResourceReference.ById<Person, UUID> owner,
      @JsonApiAttribute
          @Pattern(regexp = ".+")
          @Schema(
              type = "string",
              pattern = "^[A-Z]+$",
              requiredMode = Schema.RequiredMode.REQUIRED)
          String requiredMode,
      @JsonApiAttribute @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) @NotNull
          String notRequired,
      @JsonApiAttribute @Schema(required = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED)
          String conflicting,
      @JsonApiAttribute @Schema(required = true) String legacy,
      @JsonApiAttribute @Schema(requiredMode = Schema.RequiredMode.AUTO) @NotBlank
          String autoRequired) {}

  static Article article(String title, @Nullable String body) {
    return new Article(
        "42",
        title,
        body,
        ResourceReference.ofId(UUID.fromString("11111111-1111-4111-8111-111111111111")),
        List.of());
  }

  static Article articleWithAuthor(@Nullable String body) {
    var author =
        new Person(
            UUID.fromString("11111111-1111-4111-8111-111111111111"),
            "Ada",
            ResourceReference.ofResource(newBook("7", "Book")));
    return new Article("42", "News", body, ResourceReference.ofResource(author), List.of());
  }

  static Book newBook(String id, String title) {
    var book = new Book();
    book.setId(id);
    book.setTitle(title);
    return book;
  }

  @Bean
  JsonApi runtime(JsonMapper mapper) {
    var configured =
        mapper
            .rebuild()
            .addMixIn(Person.class, People.class)
            .addMixIn(Book.class, BookNames.class)
            .build();
    var decorators =
        ResourceDecoratorRegistry.builder()
            .register(Article.class, SpringdocTestApplication::articleLinks)
            .build();
    return JsonApiJackson3.builder(configured)
        .identifierConverter(
            value -> Directory.UNLISTED.equals(value) ? "unlisted" : Objects.toString(value, null))
        .representationPolicy(policy())
        .decorators(decorators)
        .build();
  }

  private static ResourceDecoration articleLinks(Article article) {
    var path = "/articles/" + article.id();
    var author = Link.ObjectLink.ofHref(path + "/author");
    return ResourceDecoration.builder()
        .links(Links.ofLinks(Map.of("self", new Link.StringLink(path))))
        .relationship("author", Links.ofLinks(Map.of("related", author)))
        .build();
  }

  @Bean
  OpenApiCustomizer pagination() {
    return api -> {
      var path = Objects.requireNonNull(api.getPaths().get("/paged"));
      var response = Objects.requireNonNull(path.getGet().getResponses().get("200"));
      var media = Objects.requireNonNull(response.getContent().get(JsonApi.MEDIA_TYPE));
      var links = new ObjectSchema();
      for (String name : List.of("self", "first", "last", "prev", "next")) {
        links.addProperty(name, new StringSchema().format("uri-reference"));
      }
      links.setRequired(List.of("self", "first", "last"));
      var page = new ObjectSchema().addAllOfItem(media.getSchema());
      media.schema(page.addProperty("links", links).addRequiredItem("links"));
    };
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
        .pathsToMatch("/component-collision", "/contacts", "/private-lookup")
        .addOperationCustomizer(new ReservedErrorSchema())
        .build();
  }

  private static RepresentationPolicy policy() {
    return RepresentationPolicy.defaults()
        .withIncludePolicy(
            IncludePolicy.allowing(
                Set.of(
                    RelationshipAllowance.of("articles", "author"),
                    RelationshipAllowance.of("people", "book"),
                    RelationshipAllowance.of("sections", "parent"),
                    RelationshipAllowance.of("sections", "cards"),
                    RelationshipAllowance.of("sections", "lead"))))
        .withMaxIncludeDepth(2)
        .withMaxIncludedResources(2);
  }

  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  OperationCustomizer appExample() {
    return (op, handler) -> {
      var responses = op.getResponses();
      var ok = responses.get("200");
      switch (handler.getMethod().getName()) {
        case "list" -> {
          op.addParametersItem(new QueryParameter().name("sort").style(StyleEnum.FORM));
        }
        case "manual" -> {
          for (var content :
              List.of(op.getRequestBody().getContent(), Objects.requireNonNull(ok).getContent())) {
            content.addMediaType(
                "application/json",
                new MediaType()
                    .addExamples("extra", new Example().value("extra"))
                    .addExamples("shared", new Example().value("json")));
            content.addMediaType(
                JsonApi.MEDIA_TYPE,
                new MediaType().addExamples("shared", new Example().value("vendor")));
          }
        }
        case "localError" -> {
          responses.put(
              "400", ModelCopy.deepCopy(responses.get("400")).description("Invalid input"));
        }
        case "ownedError" -> {
          responses.put("400", response("Application error", "*/*", "JsonApiErrorResponse"));
        }
        case "customStatus" -> {
          Objects.requireNonNull(ok).setDescription("Article found");
        }
        case "customSuccessSchema" -> {
          Objects.requireNonNull(ok).setDescription("Application-owned article schema");
          ok.getContent().addMediaType("application/json", reference("Article"));
        }
        case "customRange" -> {
          responses.addApiResponse(
              "2XX",
              new io.swagger.v3.oas.models.responses.ApiResponse().description("Other successes"));
        }
        case "earlier" -> {
          var content = Objects.requireNonNull(ok).getContent();
          Objects.requireNonNull(content.get("*/*"))
              .addExamples("owned", new Example().value(Map.of("app", true)));
        }
        case "customized", "customizedError" -> {
          responses.put(
              "422", response("Customized invalid", JsonApi.MEDIA_TYPE, "JsonApiErrorResponse"));
          responses.put("400", response("Bad Request", "*/*", "JsonApiErrorResponse"));
        }
        default -> {
          // Keep Springdoc's inferred response.
        }
      }
      return op;
    };
  }

  private static MediaType reference(String name) {
    return new MediaType()
        .schema(new io.swagger.v3.oas.models.media.Schema<>().$ref("#/components/schemas/" + name));
  }

  private static io.swagger.v3.oas.models.responses.ApiResponse response(
      String description, String media, String name) {
    return new io.swagger.v3.oas.models.responses.ApiResponse()
        .description(description)
        .content(new io.swagger.v3.oas.models.media.Content().addMediaType(media, reference(name)));
  }

  @GetMapping("/ordinary")
  Article ordinary() {
    return article("News", "Draft");
  }

  @RestController
  @JsonApiEndpoint
  static class LocalErrors {
    @GetMapping("/local-error")
    Article localError() {
      throw new IllegalStateException();
    }

    @GetMapping("/owned-error")
    Article ownedError() {
      return localError();
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @SuppressWarnings("unused") // Invoked by Spring MVC for the failing request.
    JsonApiErrorResponse badRequest() {
      return JsonApiErrorResponse.of(ErrorObject.ofTitle("Invalid article"));
    }
  }

  @Order(Ordered.HIGHEST_PRECEDENCE)
  static final class ReservedErrorSchema implements GlobalOperationComponentsCustomizer {

    @Override
    public io.swagger.v3.oas.models.Operation customize(
        io.swagger.v3.oas.models.Operation operation, HandlerMethod handler) {
      return operation;
    }

    @Override
    public io.swagger.v3.oas.models.Operation customize(
        io.swagger.v3.oas.models.Operation operation,
        Components components,
        HandlerMethod handler) {
      components.addSchemas(
          "Article", new ObjectSchema().addProperty("title", new StringSchema().maxLength(1)));
      components.addSchemas(
          "JsonApi.ErrorDocument", new ObjectSchema().addProperty("unrelated", new StringSchema()));
      components.addSchemas("JsonApi.LinkObject", new StringSchema());
      components.addSchemas("Contact", new ObjectSchema().description("Application contact"));
      if (Set.of("componentCollision", "privateLookup").contains(handler.getMethod().getName())) {
        components.addParameters(
            "Related", new QueryParameter().name("include").schema(new StringSchema()));
        operation.addParametersItem(
            new io.swagger.v3.oas.models.parameters.Parameter().$ref("Related"));
      }
      // Keep both unrelated schemas reachable when Springdoc prunes unused components.
      operation
          .getResponses()
          .put("418", response("Reserved", "application/json", "JsonApi.ErrorDocument"));
      operation.getResponses().put("422", response("Other", "application/json", "Article"));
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
    @ApiResponse(
        responseCode = "409",
        description = "Identity conflict",
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                examples =
                    @ExampleObject(
                        name = "conflict",
                        value =
                            """
                            {"errors":[{"title":"Article ID mismatch"}]}
                            """)))
    Article patch(@Validated(Update.class) @RequestBody Changes changes) {
      return article(
          changes.headline() == null ? "News" : changes.headline(),
          changes.body() instanceof PatchPresence.Present<String>(var body) ? body : "Draft");
    }

    @GetMapping("/articles")
    JsonApiResponse<List<Article>> list(JsonApiRequestContext context) {
      var links = new LinkedHashMap<String, @Nullable Link>();
      links.put("self", new Link.StringLink("/articles"));
      links.put("prev", null);
      var sort =
          context.query().sort().stream().map(key -> key.direction() + " " + key.field()).toList();
      return JsonApiResponse.of(List.of(articleWithAuthor("Draft")))
          .withMeta(Meta.of(Map.of("total", 1, "sort", sort)))
          .withLinks(Links.ofLinks(links));
    }

    @GetMapping("/paged")
    JsonApiResponse<List<Article>> paged(
        @RequestParam(name = "page[number]", defaultValue = "1") int page) {
      var links = new LinkedHashMap<String, @Nullable Link>();
      links.put("self", pageLink(page));
      links.put("first", pageLink(1));
      links.put("last", pageLink(2));
      if (page > 1) {
        links.put("prev", pageLink(page - 1));
      }
      if (page < 2) {
        links.put("next", pageLink(page + 1));
      }
      return JsonApiResponse.of(List.of(article("Page " + page, null)))
          .withLinks(Links.ofLinks(links));
    }

    private static Link pageLink(int page) {
      return new Link.StringLink("/paged?page%5Bnumber%5D=" + page);
    }

    @PostMapping("/contacts")
    ContactDetails createContact(@Validated(Create.class) @RequestBody ContactDetails input) {
      return input;
    }

    @PostMapping("/contacts/publish")
    ContactDetails publishContact(@Validated(Publish.class) @RequestBody ContactDetails input) {
      return input;
    }

    @PostMapping("/contacts/draft")
    ContactDetails draftContact(@Valid @RequestBody ContactDetails input) {
      return input;
    }

    @GetMapping("/special/{id:\\}}")
    @Operation(hidden = true)
    Article special() {
      return article("Special", null);
    }

    @GetMapping({"/deliveries/{id}", "/regions/{region}/shops/{shop}/deliveries/{id}"})
    Delivery delivery(@Parameter(description = "Delivery number") @PathVariable("id") String id) {
      var address = new Address();
      address.postalCode = 7;
      return new Delivery(id, address, List.of(address), Map.of("home", address));
    }

    @PostMapping("/deliveries")
    Delivery createDelivery(@Valid @RequestBody Delivery input) {
      return input;
    }

    @PatchMapping("/deliveries/{id}")
    @JsonApiPatchTarget("deliveries")
    Delivery editDelivery(
        @PathVariable("id") String id, @Valid @RequestBody DeliveryChanges input) {
      var stops =
          input.stops() instanceof PatchPresence.Present<List<Address>>(var values)
              ? values
              : List.<Address>of();
      var destination = delivery(id).destination();
      if (input.address() != null
          && input.address().street() instanceof PatchPresence.Present<String> street) {
        destination.street = Objects.requireNonNullElse(street.value(), "cleared");
      }
      return new Delivery(id, destination, stops, Map.of());
    }

    @GetMapping("/trees")
    Forest forest() {
      var root = new Node(1, List.of(new Node(0, List.of())));
      return new Forest("1", root, new Tree(root), List.of(1));
    }

    @GetMapping("/sections")
    Section section() {
      return new Section(
          "2",
          ResourceReference.ofId("1"),
          articleWithAuthor(null),
          List.of(editorialCard()),
          ResourceReference.ofId("9"),
          newBook("7", "Book"));
    }

    @PostMapping("/sections")
    Section createSection(@RequestBody Section input) {
      return section();
    }

    @GetMapping("/articles/editorial-card")
    Editorial.Card editorialCard() {
      return new Editorial.Card("1", "News", "Daily highlights");
    }

    @GetMapping("/directory-card")
    Directory.Card directoryCard() {
      return new Directory.Card(Directory.UNLISTED, "555");
    }

    @GetMapping("/books")
    Book book() {
      return newBook("1", "News");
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
      if (edit.title != null) {
        book.setTitle(edit.title);
      }
      return book;
    }

    @PatchMapping("/titles/{id}")
    @JsonApiPatchTarget("books")
    Book title(@Validated(Update.class) @RequestBody Book book) {
      return book;
    }

    @PatchMapping("/input-only/{id}")
    @JsonApiPatchTarget("articles")
    Article editInputOnly(@Valid @RequestBody InputOnlyChanges changes) {
      var body = changes.body() instanceof PatchPresence.Present<String>(var value) ? value : null;
      return article(changes.getId(), body);
    }

    @PatchMapping("/explicit/{id}")
    @JsonApiPatchTarget("articles")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                schema = @Schema(type = "object", description = "Application PATCH document")))
    Article explicitPatch(@RequestBody InputOnlyChanges changes) {
      return editInputOnly(changes);
    }

    @GetMapping("/drafts/{id}")
    DraftArticle draft() {
      var draft = new DraftArticle();
      draft.setId("1");
      draft.setTitle("Draft");
      draft.setToken("secret");
      return draft;
    }

    @GetMapping("/denied")
    @ResponseStatus(HttpStatus.FORBIDDEN)
    JsonApiErrorResponse denied() {
      var about =
          new Link.ObjectLink(
              "/help",
              "about",
              Link.ObjectLink.ofHref("/schema"),
              "Access",
              "text/html",
              List.of("en"),
              Meta.of(Map.of("public", true)),
              Map.of());
      var error =
          ErrorObject.builder()
              .code("PRIVATE")
              .title("Private")
              .links(Links.ofLinks(Map.of("about", about)))
              .build();
      return JsonApiErrorResponse.of(error)
          .withLinks(Links.ofLinks(Map.of("self", new Link.StringLink("/denied"))))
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

    @PostMapping("/unsupported")
    @ApiResponse(responseCode = "200", description = "Opaque result")
    @ApiResponse(responseCode = "400", description = "Invalid article")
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
    @Parameter(
        name = "filter[status]",
        in = ParameterIn.QUERY,
        schema = @Schema(implementation = State.class, format = "publication"))
    @Parameter(name = "page[size]", in = ParameterIn.QUERY, description = "Page size")
    Article search(@Valid @JsonApiQueryParams Search query) {
      return article(query.status() + " " + query.size(), String.join("|", query.tags()));
    }

    @GetMapping("/lookup")
    @Parameter(
        name = "include",
        in = ParameterIn.QUERY,
        schema = @Schema(type = "string", format = "paths"))
    @Parameter(
        name = "filter[code]",
        in = ParameterIn.QUERY,
        schema = @Schema(type = "string", format = "sku"))
    Article lookup(@JsonApiQueryParams Lookup query) {
      return article(query.result, null);
    }

    @GetMapping("/private-lookup")
    @Parameter(name = "include", in = ParameterIn.QUERY, hidden = true)
    @Parameter(name = "filter[code]", in = ParameterIn.QUERY, hidden = true)
    @Operation(parameters = @Parameter(name = "page[number]", hidden = true))
    Article privateLookup(@JsonApiQueryParams Lookup query) {
      return lookup(query);
    }

    @PostMapping("/assignments")
    Article assign(@Valid @RequestBody Assignment input) {
      return article("Assigned", null);
    }

    @GetMapping("/maybe")
    JsonApiNullableResponse<Article> maybe() {
      return JsonApiNullableResponse.of(null);
    }

    @GetMapping("/maybe-list")
    JsonApiNullableResponse<List<Article>> unsupportedNullableList(
        @JsonApiQueryParams Lookup query) {
      return JsonApiNullableResponse.of(null);
    }

    @PatchMapping("/authors/{id}")
    @JsonApiPatchTarget("articles")
    Article author(@Valid @RequestBody ChangeAuthor change) {
      return article("News", "Draft");
    }

    @PostMapping("/manual")
    Article manual(
        @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "Manual")
            @Validated(Create.class)
            @RequestBody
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
      return articleWithAuthor("Draft");
    }

    @PostMapping("/custom")
    @ApiResponse(
        responseCode = "200",
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                schema = @Schema(type = "object", description = "Custom result")))
    Object createCustom(@RequestBody NewArticle input) {
      return article(input.title(), null);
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
    Article componentCollision(@JsonApiQueryParams Lookup query) {
      return lookup(query);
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

    @PostMapping("/explicit")
    @ApiResponse(
        responseCode = "200",
        content =
            @Content(
                mediaType = JsonApi.MEDIA_TYPE,
                schema = @Schema(implementation = Article.class)))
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

    @PostMapping("/operation")
    @Operation(
        responses = {
          @ApiResponse(
              responseCode = "200",
              content =
                  @Content(
                      mediaType = JsonApi.MEDIA_TYPE,
                      schema = @Schema(implementation = Article.class))),
          @ApiResponse(
              responseCode = "422",
              content =
                  @Content(
                      mediaType = JsonApi.MEDIA_TYPE,
                      schema = @Schema(implementation = JsonApiErrorResponse.class)))
        },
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
}
