package org.snippetsearcher.snippets.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Scenario 1 of issue #16 against a real Redis: entries older than the retention are deleted from
 * the streams this service owns, newer ones stay. Skipped without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class StreamRetentionTest {

  private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");
  private static final String OUT = "snippets.out";
  private static final String DEAD = "snippets.dead";
  private static final String IN = "printscript.out";

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private LettuceConnectionFactory connections;
  private StringRedisTemplate redis;

  @BeforeEach
  void connect() {
    connections = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
    connections.afterPropertiesSet();
    connections.start();
    redis = new StringRedisTemplate(connections);
    redis.delete(List.of(OUT, DEAD, IN));
  }

  @AfterEach
  void disconnect() {
    connections.destroy();
  }

  @Test
  void deletesTheEntriesOlderThanTheRetentionAndKeepsTheNewerOnes() {
    add(OUT, NOW.minus(Duration.ofDays(8)));
    String recent = add(OUT, NOW.minus(Duration.ofDays(6)));
    add(DEAD, NOW.minus(Duration.ofDays(30)));
    String recentDead = add(DEAD, NOW.minus(Duration.ofHours(1)));

    retention().trim();

    assertThat(ids(OUT)).containsExactly(recent);
    assertThat(ids(DEAD)).containsExactly(recentDead);
  }

  @Test
  void leavesTheInboundStreamsToTheirProducers() {
    String old = add(IN, NOW.minus(Duration.ofDays(30)));

    retention().trim();

    assertThat(ids(IN)).containsExactly(old);
  }

  @Test
  void doesNothingOnAStreamThatDoesNotExist() {
    assertThat(retention().trimStream(OUT, NOW)).isZero();
  }

  @Test
  void keepsOwnershipHistoryByDefault() {
    String old = add(OUT, NOW.minus(Duration.ofDays(30)));
    new EventRetention(
            redis,
            mock(JdbcTemplate.class),
            OutboxTraceHeadersTest.defaultProperties(),
            Clock.fixed(NOW, ZoneOffset.UTC))
        .trim();
    assertThat(ids(OUT)).containsExactly(old);
  }

  /** Adds an entry with the id Redis would have given it at {@code at}. */
  private String add(String stream, Instant at) {
    RecordId id =
        redis
            .opsForStream()
            .add(
                StreamRecords.newRecord()
                    .in(stream)
                    .ofMap(Map.of("type", "snippet-saved"))
                    .withId(RecordId.of(at.toEpochMilli() + "-0")));
    return id.getValue();
  }

  private List<String> ids(String stream) {
    List<MapRecord<String, Object, Object>> records =
        redis.opsForStream().range(stream, Range.unbounded());
    return records.stream().map(record -> record.getId().getValue()).toList();
  }

  /** The database is not used here: the retention of processed ids is tested on its own. */
  private EventRetention retention() {
    return new EventRetention(
        redis,
        mock(JdbcTemplate.class),
        new Binder(new MapConfigurationPropertySource(Map.of("events.trim-outbound", "true")))
            .bindOrCreate("events", EventProperties.class),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }
}
