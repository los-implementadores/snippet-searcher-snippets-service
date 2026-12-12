package org.snippetsearcher.snippets.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpLanguageClientTest {

  private static final String VALIDATE = "http://printscript.test/validate";
  private static final String CODE = "println(1);";

  private MockRestServiceServer server;
  private HttpLanguageClient client;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://printscript.test");
    server = MockRestServiceServer.bindTo(builder).build();
    client = new HttpLanguageClient("printscript", builder.build());
  }

  @Test
  void sendsTheContentAndVersionAndReturnsTheViolations() {
    server
        .expect(requestTo(VALIDATE))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().json("{\"content\": \"println(1);\", \"version\": \"1.1\"}"))
        .andRespond(
            withSuccess(
                "{\"violations\": [{\"rule\": \"syntax-error\", \"message\": \"Expected ';'\","
                    + " \"line\": 1, \"column\": 11}]}",
                MediaType.APPLICATION_JSON));

    assertThat(client.validate(CODE, "1.1"))
        .containsExactly(new RuleViolation("syntax-error", "Expected ';'", 1, 11));
    server.verify();
  }

  @Test
  void versionTheLanguageServiceRejectsIsABadRequestWithItsDetail() {
    server
        .expect(requestTo(VALIDATE))
        .andRespond(
            withBadRequest()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(
                    "{\"type\": \"about:blank\", \"title\": \"Bad Request\", \"status\": 400,"
                        + " \"detail\": \"Unsupported version: 9.9\"}"));

    assertThatThrownBy(() -> client.validate(CODE, "9.9"))
        .isInstanceOf(BadRequestException.class)
        .hasMessage("Unsupported version: 9.9");
  }

  @Test
  void badRequestWithoutAProblemBodyStillIsABadRequest() {
    server.expect(requestTo(VALIDATE)).andRespond(withBadRequest());

    assertThatThrownBy(() -> client.validate(CODE, "9.9"))
        .isInstanceOf(BadRequestException.class)
        .hasMessageContaining("printscript");
  }

  @Test
  void otherClientErrorsAreDownstreamErrors() {
    server.expect(requestTo(VALIDATE)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

    assertThatThrownBy(() -> client.validate(CODE, "1.1"))
        .isInstanceOf(DownstreamServiceException.class);
  }

  @Test
  void serverErrorsAreDownstreamErrors() {
    server.expect(requestTo(VALIDATE)).andRespond(withServerError());

    assertThatThrownBy(() -> client.validate(CODE, "1.1"))
        .isInstanceOf(DownstreamServiceException.class);
  }
}
