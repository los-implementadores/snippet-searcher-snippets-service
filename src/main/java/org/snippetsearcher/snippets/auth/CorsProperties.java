package org.snippetsearcher.snippets.auth;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Origins allowed to call the API from a browser ({@code CORS_ALLOWED_ORIGINS}, comma separated).
 * They also limit who may open the WebSocket of an interactive run ({@code RunSocketConfig}).
 */
@ConfigurationProperties("cors")
public record CorsProperties(List<String> allowedOrigins) {

  public CorsProperties {
    allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
  }
}
