package org.snippetsearcher.snippets.language;

import java.util.List;
import java.util.function.Supplier;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * HTTP adapter for a language service.
 *
 * <pre>
 * POST /validate  {content, version}          -> {violations: [RuleViolation]}
 * POST /lint      {content, version, ownerId} -> {violations: [RuleViolation]}
 * POST /format    {content, version, ownerId} -> {content}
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
    return call(() ->
            post("/validate", new AnalysisRequest(content, version, null), Violations.class))
        .violations();
  }

  @Override
  public List<RuleViolation> lint(String content, String version, String ownerId) {
    return call(() ->
            post("/lint", new AnalysisRequest(content, version, ownerId), Violations.class))
        .violations();
  }

  @Override
  public String format(String content, String version, String ownerId) {
    return call(() ->
            post("/format", new AnalysisRequest(content, version, ownerId), FormattedContent.class))
        .content();
  }

  private <T> T post(String path, AnalysisRequest body, Class<T> responseType) {
    return restClient
        .post()
        .uri(path)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .retrieve()
        .body(responseType);
  }

  private <T> T call(Supplier<T> request) {
    try {
      T response = request.get();
      if (response == null) {
        throw new DownstreamServiceException(
            "Language service '" + language + "' returned an empty response", null);
      }
      return response;
    } catch (RestClientException e) {
      throw new DownstreamServiceException("Language service '" + language + "' failed", e);
    }
  }

  private record AnalysisRequest(String content, String version, String ownerId) {}

  private record Violations(List<RuleViolation> violations) {
    Violations {
      violations = violations == null ? List.of() : violations;
    }
  }

  private record FormattedContent(String content) {}
}
