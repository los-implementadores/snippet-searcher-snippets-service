package org.snippetsearcher.snippets.events;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps Redis and the database from growing forever: deletes what is older than {@code retention}
 * from the streams this service owns (the outbound and the dead letter streams) and from {@code
 * processed_message}. The inbound streams belong to their producers, which trim them.
 *
 * <p>Streams are trimmed by age ({@code XTRIM MINID}), not by length, so a consumer that fell
 * behind loses nothing newer than {@code retention}. An entry id starts with the time it was added
 * in milliseconds, so the cutoff id is that time.
 *
 * <p>Outbound trimming is opt-in because permissions bootstraps ownership from its history.
 * Processed ids are kept unless a replay bound is configured and agreed with every producer.
 */
@Component
@ConditionalOnProperty(name = "events.enabled", havingValue = "true", matchIfMissing = true)
public class EventRetention {

  private static final Logger LOGGER = LoggerFactory.getLogger(EventRetention.class);

  private final StringRedisTemplate redis;
  private final JdbcTemplate jdbc;
  private final EventProperties properties;
  private final Clock clock;

  @Autowired
  public EventRetention(StringRedisTemplate redis, JdbcTemplate jdbc, EventProperties properties) {
    this(redis, jdbc, properties, Clock.systemUTC());
  }

  EventRetention(
      StringRedisTemplate redis, JdbcTemplate jdbc, EventProperties properties, Clock clock) {
    this.redis = redis;
    this.jdbc = jdbc;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(
      fixedDelayString = "${events.retention-interval-ms:3600000}",
      initialDelayString = "${events.retention-initial-delay-ms:60000}")
  public void trim() {
    Instant cutoff = clock.instant().minus(properties.retention());
    if (properties.trimOutbound()) {
      trimStream(properties.outboundStream(), cutoff);
    }
    trimStream(properties.deadLetterStream(), cutoff);
    if (properties.processedIdRetention() != null) {
      deleteProcessedIds(clock.instant().minus(properties.processedIdRetention()));
    }
  }

  /** Deletes the entries added before {@code cutoff}. Returns how many were deleted. */
  long trimStream(String stream, Instant cutoff) {
    String minId = cutoff.toEpochMilli() + "-0";
    try {
      Long deleted =
          redis.execute(
              (RedisCallback<Long>)
                  connection ->
                      (Long)
                          connection.execute(
                              "XTRIM",
                              stream.getBytes(StandardCharsets.UTF_8),
                              "MINID".getBytes(StandardCharsets.UTF_8),
                              minId.getBytes(StandardCharsets.UTF_8)));
      long count = deleted == null ? 0 : deleted;
      if (count > 0) {
        LOGGER.info("Trimmed {} entries older than {} from {}", count, cutoff, stream);
      }
      return count;
    } catch (DataAccessException e) {
      // Redis is down: the entries are trimmed on the next run.
      LOGGER.warn("Could not trim {}: {}", stream, e.getMessage());
      return 0;
    }
  }

  /** Deletes the ids processed before {@code cutoff}. Returns how many were deleted. */
  int deleteProcessedIds(Instant cutoff) {
    try {
      int deleted =
          jdbc.update(
              "DELETE FROM processed_message WHERE processed_at < ?",
              OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC));
      if (deleted > 0) {
        LOGGER.info("Deleted {} processed message ids older than {}", deleted, cutoff);
      }
      return deleted;
    } catch (DataAccessException e) {
      LOGGER.warn("Could not delete old processed message ids: {}", e.getMessage());
      return 0;
    }
  }
}
