package org.snippetsearcher.snippets.events;

import java.util.UUID;
import org.slf4j.MDC;
import org.snippetsearcher.snippets.observability.CorrelationId;

/**
 * The correlation id travels with every event so a flow can be followed across services. While a
 * request or a message is handled, its id is in the MDC and the events it causes inherit it.
 */
final class CorrelationIds {

  static final String MDC_KEY = CorrelationId.MDC_KEY;

  private CorrelationIds() {}

  static String currentOrNew() {
    return orNew(MDC.get(MDC_KEY));
  }

  static String orNew(String correlationId) {
    return correlationId == null || correlationId.isBlank()
        ? UUID.randomUUID().toString()
        : correlationId;
  }
}
