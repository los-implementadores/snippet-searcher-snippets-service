package org.snippetsearcher.snippets.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Scenario 2 of issue #16: ids processed before the retention are deleted, newer ones stay. */
class ProcessedMessageRetentionTest {

  private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

  private JdbcTemplate jdbc;

  @BeforeEach
  void migrate() {
    DriverManagerDataSource database =
        new DriverManagerDataSource(
            "jdbc:h2:mem:retention-"
                + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "sa",
            "");
    Flyway.configure().dataSource(database).load().migrate();
    jdbc = new JdbcTemplate(database);
  }

  @Test
  void deletesTheIdsProcessedBeforeTheRetention() {
    processed("old", NOW.minus(Duration.ofDays(8)));
    processed("recent", NOW.minus(Duration.ofDays(6)));

    int deleted = retention().deleteProcessedIds(NOW.minus(Duration.ofDays(7)));

    assertThat(deleted).isOne();
    assertThat(jdbc.queryForList("SELECT message_id FROM processed_message", String.class))
        .isEqualTo(List.of("recent"));
  }

  @Test
  void usesTheConfiguredRetention() {
    processed("old", NOW.minus(Duration.ofDays(8)));
    processed("recent", NOW.minus(Duration.ofDays(6)));

    retention().trim();

    assertThat(jdbc.queryForList("SELECT message_id FROM processed_message", String.class))
        .isEqualTo(List.of("recent"));
  }

  private void processed(String messageId, Instant at) {
    jdbc.update(
        "INSERT INTO processed_message (message_id, processed_at) VALUES (?, ?)",
        messageId,
        OffsetDateTime.ofInstant(at, ZoneOffset.UTC));
  }

  /** Redis is a mock that answers nothing: trimming the streams is covered elsewhere. */
  private EventRetention retention() {
    return new EventRetention(
        mock(StringRedisTemplate.class),
        jdbc,
        OutboxTraceHeadersTest.defaultProperties(),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }
}
