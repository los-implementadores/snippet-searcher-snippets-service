package org.snippetsearcher.snippets.language;

import java.util.List;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * HTTP adapter for a language service.
 *
 * <pre>
 * POST /validate  {content, version}  -> {violations: [RuleViolation]}   (empty = valid)
 *                                     -> 400 problem+json                (unknown version, ...)
 * </pre>
 *
 * <p>A {@code 400} means the language service rejects the request, not that it failed: the version
 * of a language is its service's to accept, so the user gets a {@code 400} with the service's
 * {@code detail}. Any other failure is a {@link DownstreamServiceException}.
 */
public class HttpLanguageClient implements LanguageClient {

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
}
