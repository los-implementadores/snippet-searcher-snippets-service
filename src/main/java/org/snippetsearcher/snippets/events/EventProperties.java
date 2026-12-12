package org.snippetsearcher.snippets.events;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Redis Streams this service talks through. It publishes what happened to its snippets to {@code
 * outboundStream} and consumes the streams where other services publish what happened to them
 * ({@code inboundStreams}), each with its own consumer group, so other services can read the same
 * streams without taking messages away from this one.
 *
 * @param enabled whether the outbox relay and the inbound consumer run (off in tests)
 * @param outboundStream where this service publishes what happened to its snippets
 * @param inboundStreams the other services' outbound streams this service reacts to: one per
 *     language service, plus the permissions service
 * @param internalStream where this service sends messages to itself (e.g. one reanalysis request
 *     per snippet); only this service consumes it
 * @param deadLetterStream where messages that could not be processed end up
 * @param consumerGroup consumer group shared by every replica of this service
 * @param consumerName name of this replica inside the group
 * @param batchSize messages read, retried or relayed per poll, per stream
 * @param retryAfter how long a failed message waits before it is retried
 * @param maxDeliveries attempts before a message is moved to the dead letter stream
 * @param retention how long entries stay in streams selected for retention
 * @param trimOutbound whether consumers can bootstrap without outbound history
 * @param processedIdRetention optional deduplication window agreed with every inbound producer
 */
@ConfigurationProperties("events")
public record EventProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("snippets.out") String outboundStream,
    @DefaultValue({"printscript.out", "permissions.out"}) List<String> inboundStreams,
    @DefaultValue("snippets.internal") String internalStream,
    @DefaultValue("snippets.dead") String deadLetterStream,
    @DefaultValue("snippets") String consumerGroup,
    @DefaultValue("snippets") String consumerName,
    @DefaultValue("100") int batchSize,
    @DefaultValue("30s") Duration retryAfter,
    @DefaultValue("5") int maxDeliveries,
    @DefaultValue("7d") Duration retention,
    @DefaultValue("false") boolean trimOutbound,
    Duration processedIdRetention) {

  public EventProperties {
    inboundStreams = List.copyOf(inboundStreams);
    if (retention.isZero()
        || retention.isNegative()
        || (processedIdRetention != null
            && (processedIdRetention.isZero() || processedIdRetention.isNegative()))) {
      throw new IllegalArgumentException("Event retention must be positive");
    }
  }

  /** Every stream this service consumes: the other services' and its own internal one. */
  public List<String> consumedStreams() {
    return Stream.concat(inboundStreams.stream(), Stream.of(internalStream)).toList();
  }
}
