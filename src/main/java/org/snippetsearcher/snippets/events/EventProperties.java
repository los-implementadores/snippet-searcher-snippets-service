package org.snippetsearcher.snippets.events;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Redis Streams this service talks through. It only knows its own two streams: it publishes to
 * {@code outboundStream} and consumes {@code inboundStream}. The event mediator routes everything
 * else.
 *
 * @param enabled whether the outbox relay and the inbound consumer run (off in tests)
 * @param outboundStream where this service publishes what happened to its snippets
 * @param inboundStream where the mediator writes the messages for this service
 * @param consumerGroup consumer group shared by every replica of this service
 * @param consumerName name of this replica inside the group
 * @param batchSize messages read, retried or relayed per poll
 * @param retryAfter how long a failed message waits before it is retried
 * @param maxDeliveries attempts before a message is moved to the dead letter stream
 */
@ConfigurationProperties("events")
public record EventProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("snippets.out") String outboundStream,
    @DefaultValue("snippets.in") String inboundStream,
    @DefaultValue("snippets") String consumerGroup,
    @DefaultValue("snippets") String consumerName,
    @DefaultValue("100") int batchSize,
    @DefaultValue("30s") Duration retryAfter,
    @DefaultValue("5") int maxDeliveries) {

  /** Messages that could not be processed end up here, for someone to look at them. */
  public String deadLetterStream() {
    return inboundStream + ".dead";
  }
}
