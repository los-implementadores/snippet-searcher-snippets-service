package org.snippetsearcher.snippets.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The client side of {@code POST /tests/run/stream} (US 9). */
class HttpLanguageClientRunTestTest {

  private static final String STREAM = "http://printscript.test/tests/run/stream";

  private static final TestRunRequest REQUEST =
      new TestRunRequest("println(readInput(\"N?\"));", "1.1", List.of("4"), List.of("N?", "4"));

  private MockRestServiceServer server;
  private HttpLanguageClient client;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://printscript.test");
    server = MockRestServiceServer.bindTo(builder).build();
    client = new HttpLanguageClient("printscript", builder.build());
  }

  @Test
  void passesEachOutputOnAndReturnsTheResult() {
    server
        .expect(requestTo(STREAM))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE))
        .andExpect(
            content()
                .json(
                    """
                    {"content": "println(readInput(\\"N?\\"));", "version": "1.1",
                     "inputs": ["4"], "expectedOutputs": ["N?", "4"]}
                    """))
        .andRespond(
            withSuccess(
                """
                event:output
                data:{"line":"N?"}

                event: output
                data: {"line":"4"}

                event:finished
                data:{"result":"success","outputs":["N?","4"]}

                """,
                MediaType.TEXT_EVENT_STREAM));
    List<String> told = new ArrayList<>();

    TestRunResult result = client.runTest(REQUEST, told::add);

    assertThat(told).containsExactly("N?", "4");
    assertThat(result).isEqualTo(new TestRunResult("success", List.of("N?", "4"), null));
  }

  @Test
  void returnsTheErrorOfAFailingTest() {
    server
        .expect(requestTo(STREAM))
        .andRespond(
            withSuccess(
                """
                event:finished
                data:{"result":"fail","outputs":[],"error":"runtime-error: boom"}

                """,
                MediaType.TEXT_EVENT_STREAM));

    TestRunResult result = client.runTest(REQUEST, new ArrayList<String>()::add);

    assertThat(result.result()).isEqualTo("fail");
    assertThat(result.error()).isEqualTo("runtime-error: boom");
  }

  @Test
  void aStreamWithoutAResultIsADownstreamFailure() {
    server
        .expect(requestTo(STREAM))
        .andRespond(
            withSuccess("event:output\ndata:{\"line\":\"N?\"}\n\n", MediaType.TEXT_EVENT_STREAM));

    assertThatThrownBy(() -> client.runTest(REQUEST, new ArrayList<String>()::add))
        .isInstanceOf(DownstreamServiceException.class)
        .hasMessageContaining("without a result");
  }

  @Test
  void anErrorStatusIsADownstreamFailure() {
    server.expect(requestTo(STREAM)).andRespond(withServerError());

    assertThatThrownBy(() -> client.runTest(REQUEST, new ArrayList<String>()::add))
        .isInstanceOf(DownstreamServiceException.class);
  }
}
