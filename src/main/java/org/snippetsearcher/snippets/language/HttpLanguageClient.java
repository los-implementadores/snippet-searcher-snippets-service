package org.snippetsearcher.snippets.language;

import java.util.List;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * HTTP adapter for a language service.
 *
 * <pre>
 * POST /validate  {content, version}  -> {violations: [RuleViolation]}   (empty = valid)
 * </pre>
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
    } catch (RestClientException e) {
      throw new DownstreamServiceException("Language service '" + language + "' failed", e);
    }
    if (response == null) {
      throw new DownstreamServiceException(
          "Language service '" + language + "' returned an empty response", null);
    }
    return response.violations();
  }

  private record ValidationRequest(String content, String version) {}

  private record Violations(List<RuleViolation> violations) {
    Violations {
      violations = violations == null ? List.of() : violations;
    }
  }
}
