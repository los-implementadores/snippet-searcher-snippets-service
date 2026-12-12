package org.snippetsearcher.snippets.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Two replicas relaying the same outbox at once, against a real Postgres (H2 doesn't lock rows the
 * same way) and a real Redis: each event reaches the stream once (issue #15). Skipped without
 * Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class OutboxRelayReplicasTest {

  private static final int EVENTS = 100;
  private static final int REPLICAS = 2;

  @Container
  static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private JdbcTemplate jdbc;
  private DataSourceTransactionManager transactions;
  private LettuceConnectionFactory connections;
  private StringRedisTemplate redis;
  private EventProperties properties;

  @BeforeEach
  void setUp() {
    DriverManagerDataSource database =
        new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    Flyway.configure().dataSource(database).load().migrate();
    jdbc = new JdbcTemplate(database);
    transactions = new DataSourceTransactionManager(database);

    connections =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
    connections.afterPropertiesSet();
    connections.start();
    redis = new StringRedisTemplate(connections);
    redis.delete("snippets.out");

    // Small batches, so the replicas compete for the same rows many times.
    properties =
        new Binder(new MapConfigurationPropertySource(Map.of("events.batch-size", "5")))
            .bindOrCreate("events", EventProperties.class);
  }

  @AfterEach
  void tearDown() {
    connections.destroy();
  }

  @Test
  void eachEventIsPublishedOnceWithTwoReplicas() throws Exception {
    for (int i = 0; i < EVENTS; i++) {
      jdbc.update(
          "INSERT INTO outbox_message (message_id, type, correlation_id, payload, created_at)"
              + " VALUES (?, ?, ?, ?, ?)",
          "event-" + i,
          "snippet-saved",
          UUID.randomUUID().toString(),
          "{\"n\":" + i + "}",
          OffsetDateTime.now(ZoneOffset.UTC));
    }

    ExecutorService pool = Executors.newFixedThreadPool(REPLICAS);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> replicas = new ArrayList<>();
    for (int r = 0; r < REPLICAS; r++) {
      OutboxRelay relay = new OutboxRelay(jdbc, redis, properties, transactions);
      replicas.add(
          pool.submit(
              () -> {
                start.await();
                while (pending() > 0) {
                  relay.relay();
                }
                return null;
              }));
    }
    start.countDown();
    for (Future<?> replica : replicas) {
      replica.get(30, TimeUnit.SECONDS);
    }
    pool.shutdown();

    List<MapRecord<String, Object, Object>> entries =
        redis.opsForStream().range("snippets.out", Range.unbounded());
    Set<Object> ids = new HashSet<>();
    entries.forEach(entry -> ids.add(entry.getValue().get("id")));
    assertThat(ids).hasSize(EVENTS);
    assertThat(entries).hasSize(EVENTS);
    assertThat(pending()).isZero();
  }

  private long pending() {
    return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_message", Long.class);
  }
}
