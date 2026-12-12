package org.snippetsearcher.snippets.events;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves stored events from the outbox to the outbound or internal stream, oldest first. An event is deleted
 * from the outbox only after Redis accepted it, so a crash in between publishes it twice, never
 * zero times: consumers deduplicate by message id.
 *
 * <p>Each poll locks its batch with {@code FOR UPDATE SKIP LOCKED} until it commits, so several
 * replicas take different batches instead of publishing the same events (issue #15). Events of
 * different batches can then reach the stream out of order; the revisions already discard results
 * that arrive late.
 */
@Component
@ConditionalOnProperty(name = "events.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

  private static final Logger LOGGER = LoggerFactory.getLogger(OutboxRelay.class);

  private final JdbcTemplate jdbc;
  private final StringRedisTemplate redis;
  private final EventProperties properties;
  private final TransactionTemplate transaction;

  public OutboxRelay(
      JdbcTemplate jdbc,
      StringRedisTemplate redis,
      EventProperties properties,
      PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.redis = redis;
    this.properties = properties;
    this.transaction = new TransactionTemplate(transactionManager);
  }

  @Scheduled(fixedDelayString = "${events.poll-interval-ms:500}")
  public void relay() {
    try {
      transaction.executeWithoutResult(status -> relayBatch());
    } catch (DataAccessException e) {
      // Redis or the database is down: the events stay in the outbox until the next poll.
      LOGGER.warn("Could not relay events to {}: {}", properties.outboundStream(), e.getMessage());
    }
  }

  /**
   * Runs in one transaction: the rows stay locked, so no other replica takes them, until the
   * deletes commit. If Redis fails halfway, the events already published are still deleted.
   */
  private void relayBatch() {
    for (Pending event : nextBatch()) {
      try {
        redis
            .opsForStream()
            .add(
                StreamRecords.newRecord()
                    .in(
                        event.internal()
                            ? properties.internalStream()
                            : properties.outboundStream())
                    .ofMap(event.message().toFields()));
      } catch (DataAccessException e) {
        LOGGER.warn(
            "Could not relay events to {}: {}", properties.outboundStream(), e.getMessage());
        return;
      }
      jdbc.update("DELETE FROM outbox_message WHERE position = ?", event.position());
    }
  }

  private List<Pending> nextBatch() {
    return jdbc.query(
        "SELECT position, message_id, type, correlation_id, payload, trace_headers, internal"
            + " FROM outbox_message"
            + " ORDER BY position LIMIT ?"
            + " FOR UPDATE SKIP LOCKED",
        (row, index) ->
            new Pending(
                row.getLong("position"),
                new EventMessage(
                    row.getString("message_id"),
                    row.getString("type"),
                    row.getString("correlation_id"),
                    row.getString("payload"),
                    row.getString("trace_headers")),
                row.getBoolean("internal")),
        properties.batchSize());
  }

  private record Pending(long position, EventMessage message, boolean internal) {}
}
