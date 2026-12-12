package org.snippetsearcher.snippets.testcase;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limits of a test run seen from this service (US 9).
 *
 * @param timeout how long the stream to the UI stays open, and the longest a user's lock lives if a
 *     replica dies mid-run; 30 seconds if not set. The language service has its own, shorter, limit
 *     for the run itself
 */
@ConfigurationProperties("tests.run")
public record TestRunProperties(Duration timeout) {

  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

  public TestRunProperties {
    timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("tests.run.timeout must be positive");
    }
  }
}
