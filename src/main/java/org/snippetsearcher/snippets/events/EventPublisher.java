package org.snippetsearcher.snippets.events;

/**
 * Publishes to this service's outbound stream. It doesn't know who consumes each event: every
 * interested service reads the stream with its own consumer group.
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

  /**
   * Like {@link #publish}, but to this service's internal stream, which only this service consumes:
   * to split a large job into messages that are processed, retried and dead-lettered one by one.
   */
  void publishInternal(String type, Object payload);
}
