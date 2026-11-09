package org.snippetsearcher.snippets.events;

/**
 * Publishes to this service's outbound stream. Who consumes each event is decided by the event
 * mediator, not here.
 */
public interface EventPublisher {

  /**
   * Publishes the event when the current transaction commits. If the transaction rolls back, the
   * event is never published.
   *
   * @param type event type, e.g. {@code snippet-saved}
   * @param payload serialized as JSON
   */
  void publish(String type, Object payload);
}
