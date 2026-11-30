package com.kazforge.jsonapi.bootconsumer;

import static org.junit.jupiter.api.Assertions.*;

import com.kazforge.jsonapi.example.boot.ArticleApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    classes = ArticleApplication.class,
    properties = "spring.mvc.problemdetails.enabled=true",
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({
  BootHttpTest.Linkage.class,
  BootHttpTest.Commands.class,
  ApplicationPolicyTest.ValidationAdvice.class
})
class ProblemDetailsHttpTest {
  private static final String API = "application/vnd.api+json";
  private static final String PROBLEM = "application/problem+json";

  @Value("${local.server.port}")
  int port;

  @Autowired JsonMapper mapper;

  @Test
  void enabledAdviceHandlesMvcConversionAndStatusExceptionsBeforeTheAdapter() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      assertProblem(client, request("/linkage/private-value").build(), 400);
      assertProblem(client, request("/linkage/unavailable").build(), 499);
      assertProblem(
          client,
          request("/articles")
              .header("Content-Type", API)
              .POST(HttpRequest.BodyPublishers.ofString("{"))
              .build(),
          400);
    }
  }

  @Test
  void enabledAdviceKeepsCreatePolicyStatusWithoutExposingTheCause() throws Exception {
    var request =
        request("/uuid/articles")
            .header("Content-Type", API)
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    """
                    {"data":{"type":"articles","id":"private-not-a-uuid"}}
                    """))
            .build();
    try (var client = HttpClient.newHttpClient()) {
      var response = assertProblem(client, request, 403);
      assertFalse(response.body().contains("private"));
      assertFalse(response.body().contains("JsonApiMappingException"));
      assertFalse(response.body().contains("Client-generated IDs are not allowed on create"));
    }
  }

  @Test
  void higherPriorityApplicationAdviceStillWritesExplicitJsonApiErrors() throws Exception {
    var request =
        request("/articles/42")
            .header("Content-Type", API)
            .method(
                "PATCH",
                HttpRequest.BodyPublishers.ofString(
                    """
                    {"data":{"type":"articles","id":"42","attributes":{"title":null}}}
                    """))
            .build();
    try (var client = HttpClient.newHttpClient()) {
      var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(422, response.statusCode(), response::body);
      assertEquals(API, response.headers().firstValue("Content-Type").orElseThrow());
      assertEquals(
          "INVALID_FIELD", mapper.readTree(response.body()).at("/errors/0/code").asString());
    }
  }

  private HttpResponse<String> assertProblem(HttpClient client, HttpRequest request, int status)
      throws Exception {
    var response = client.send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(status, response.statusCode(), response::body);
    assertEquals(
        PROBLEM, response.headers().firstValue("Content-Type").orElseThrow(), response::body);
    assertEquals(status, mapper.readTree(response.body()).path("status").asInt());
    return response;
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .header("Accept", API + ", " + PROBLEM);
  }
}
