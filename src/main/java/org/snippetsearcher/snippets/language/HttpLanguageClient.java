package org.snippetsearcher.snippets.language;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP adapter for a language service.
 *
 * <pre>
 * POST /validate  {content, version}  -> {violations: [RuleViolation]}   (empty = valid)
 *                                     -> 400 problem+json                (unknown version, ...)
 * POST /tests/run/stream  {content, version, inputs, expectedOutputs}
 *                     -> text/event-stream: output {line}*, finished {result, outputs, error?}
 * </pre>
 *
 * <p>A {@code 400} means the language service rejects the request, not that it failed: the version
 * of a language is its service's to accept, so the user gets a {@code 400} with the service's
 * {@code detail}. Any other failure is a {@link DownstreamServiceException}.
 */
public class HttpLanguageClient implements LanguageClient {

  private static final String OUTPUT_EVENT = "output";
  private static final String FINISHED_EVENT = "finished";
  private static final ObjectMapper JSON = new ObjectMapper();

  private final String language;
  private final RestClient restClient;

  public HttpLanguageClient(String language, RestClient restClient) {
    this.language = language;
    this.restClient = restClient;
  }

  @Override
  public List<RuleViolation> validate(String content, String version) {
    Violations response;
    try {
      response =
          restClient
              .post()
              .uri("/validate")
              .contentType(MediaType.APPLICATION_JSON)
              .body(new ValidationRequest(content, version))
              .retrieve()
              .body(Violations.class);
    } catch (HttpClientErrorException.BadRequest e) {
      throw new BadRequestException(rejection(e));
    } catch (RestClientException e) {
      throw new DownstreamServiceException("Language service '" + language + "' failed", e);
    }
    if (response == null) {
      throw new DownstreamServiceException(
          "Language service '" + language + "' returned an empty response", null);
    }
    return response.violations();
  }

  /** The {@code detail} of the RFC 7807 body, or a generic message if there is none. */
  private String rejection(HttpClientErrorException e) {
    String detail;
    try {
      ProblemDetail problem = e.getResponseBodyAs(ProblemDetail.class);
      detail = problem == null ? null : problem.getDetail();
    } catch (RestClientException | IllegalStateException unreadable) {
      detail = null;
    }
    return detail == null || detail.isBlank()
        ? "Language service '" + language + "' rejected the snippet"
        : detail;
  }

  private record ValidationRequest(String content, String version) {}

  private record Violations(List<RuleViolation> violations) {
    Violations {
      violations = violations == null ? List.of() : violations;
    }
  }

  @Override
  public TestRunResult runTest(TestRunRequest request, Consumer<String> onOutput) {
    return runTest(request, onOutput, new RunCancellation());
  }

  @Override
  public TestRunResult runTest(
      TestRunRequest request, Consumer<String> onOutput, RunCancellation cancellation) {
    try {
      return restClient
          .post()
          .uri("/tests/run/stream")
          .contentType(MediaType.APPLICATION_JSON)
          .accept(MediaType.TEXT_EVENT_STREAM)
          .body(request)
          .exchange(
              (clientRequest, response) -> {
                if (!response.getStatusCode().is2xxSuccessful()) {
                  throw new DownstreamServiceException(
                      "Language service '"
                          + language
                          + "' answered "
                          + response.getStatusCode().value()
                          + " to a test run",
                      null);
                }
                cancellation.onCancel(response::close);
                return readEvents(response.getBody(), onOutput);
              });
    } catch (RestClientException e) {
      throw new DownstreamServiceException("Language service '" + language + "' failed", e);
    }
  }

  /**
   * Reads the Server-Sent Events of a test run: each {@code output} goes to {@code onOutput} as it
   * arrives, and {@code finished} is the result.
   */
  private TestRunResult readEvents(InputStream body, Consumer<String> onOutput) throws IOException {
    BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
    String event = null;
    StringBuilder data = new StringBuilder();
    for (String line = reader.readLine(); line != null; line = reader.readLine()) {
      if (line.isEmpty()) {
        if (OUTPUT_EVENT.equals(event)) {
          onOutput.accept(parse(data.toString(), OutputEvent.class).line());
        } else if (FINISHED_EVENT.equals(event)) {
          return parse(data.toString(), TestRunResult.class);
        }
        event = null;
        data.setLength(0);
      } else if (line.startsWith("event:")) {
        event = field(line, "event:");
      } else if (line.startsWith("data:")) {
        if (!data.isEmpty()) {
          data.append('\n');
        }
        data.append(field(line, "data:"));
      }
    }
    throw new DownstreamServiceException(
        "Language service '" + language + "' ended a test run without a result", null);
  }

  private <T> T parse(String data, Class<T> type) {
    try {
      return JSON.readValue(data, type);
    } catch (JacksonException e) {
      throw new DownstreamServiceException(
          "Language service '" + language + "' sent an unreadable test event", e);
    }
  }

  /** The value of an SSE field, without the one optional space after the colon. */
  private static String field(String line, String name) {
    String value = line.substring(name.length());
    return value.startsWith(" ") ? value.substring(1) : value;
  }

  private record OutputEvent(String line) {}
}
