package org.snippetsearcher.snippets.language;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Supported languages, keyed by name. Adding a language means deploying a service that implements
 * the language contract and registering it here.
 */
@ConfigurationProperties("languages")
public record LanguageProperties(Map<String, Provider> providers) {

  public LanguageProperties {
    providers = providers == null ? Map.of() : providers;
  }

  /**
   * @param url base url of the language service
   * @param extension file extension used when downloading a snippet
   * @param versions language versions the service can handle
   */
  public record Provider(String url, String extension, List<String> versions) {

    public Provider {
      versions = versions == null ? List.of() : List.copyOf(versions);
    }
  }
}
