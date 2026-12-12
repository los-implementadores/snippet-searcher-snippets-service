package org.snippetsearcher.snippets.language;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Supported languages, keyed by name. Adding a language means deploying a service that implements
 * the language contract and registering it here.
 *
 * <p>Only what routing needs lives here: where each service is and the extension of its files. The
 * versions of a language are its service's: it accepts or rejects them on {@code POST /validate},
 * so a new version does not need a change in this service.
 */
@ConfigurationProperties("languages")
public record LanguageProperties(Map<String, Provider> providers) {

  public LanguageProperties {
    providers = providers == null ? Map.of() : providers;
  }

  /**
   * @param url base url of the language service
   * @param extension file extension used when downloading a snippet
   */
  public record Provider(String url, String extension) {}
}
