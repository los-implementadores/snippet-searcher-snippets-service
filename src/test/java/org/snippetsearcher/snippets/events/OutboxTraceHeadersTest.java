package org.snippetsearcher.snippets.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/**
 * The trace headers are taken when the event is stored, inside the transaction that caused it, and
 * the relay writes them as the {@code traceHeaders} field of the entry (issue #9). The outbox table
 * comes from the real migrations.
 */
class OutboxTraceHeadersTest {

  private static final Map<String, String> HEADERS =
      Map.of(
          "traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
          "newrelic", "eyJ2IjpbMCwxXX0=");

  private final ObjectMapper json = new ObjectMapper();
  private JdbcTemplate jdbc;
  private DataSourceTransactionManager transactions;

  @BeforeEach
  void migrate() {
    DriverManagerDataSource database =
        new DriverManagerDataSource(
            "jdbc:h2:mem:outbox-"
                + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "sa",
            "");
    Flyway.configure().dataSource(database).load().migrate();
    jdbc = new JdbcTemplate(database);
    transactions = new DataSourceTransactionManager(database);
  }

  @Test
  void storesTheHeadersOfTheCurrentTransactionWithTheEvent() {
    publisher(new RecordingTracePropagation(HEADERS)).publish("snippet-saved", Map.of("a", 1));

    String stored = jdbc.queryForObject("SELECT trace_headers FROM outbox_message", String.class);
    assertThat(TraceHeaders.fromJson(json, stored)).isEqualTo(HEADERS);
  }

  @Test
  void storesNoHeadersWithoutATransaction() {
    publisher(TracePropagation.NONE).publish("snippet-saved", Map.of("a", 1));

    assertThat(jdbc.queryForObject("SELECT trace_headers FROM outbox_message", String.class))
        .isNull();
  }

  @Test
  void relaysTheStoredHeadersAsTheTraceHeadersField() {
    publisher(new RecordingTracePropagation(HEADERS)).publish("snippet-saved", Map.of("a", 1));

    Map<String, String> fields = relayOne();

    assertThat(fields).containsEntry("type", "snippet-saved").containsKey("traceHeaders");
    assertThat(TraceHeaders.fromJson(json, fields.get("traceHeaders"))).isEqualTo(HEADERS);
  }

  @Test
  void relaysWithoutTheFieldWhenThereAreNoHeaders() {
    publisher(TracePropagation.NONE).publish("snippet-saved", Map.of("a", 1));

    assertThat(relayOne()).containsKeys("id", "type", "payload").doesNotContainKey("traceHeaders");
  }

  /** Called directly, without Spring: the MANDATORY transaction is not enforced here. */
  private OutboxEventPublisher publisher(TracePropagation tracing) {
    return new OutboxEventPublisher(jdbc, json, tracing);
  }

  @SuppressWarnings("unchecked")
  private Map<String, String> relayOne() {
    StringRedisTemplate redis = mock(StringRedisTemplate.class);
    StreamOperations<String, Object, Object> stream = mock(StreamOperations.class);
    when(redis.opsForStream()).thenReturn(stream);

    new OutboxRelay(jdbc, redis, defaultProperties(), transactions).relay();

    ArgumentCaptor<MapRecord<String, String, String>> record =
        ArgumentCaptor.forClass(MapRecord.class);
    verify(stream).add(record.capture());
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_message", Long.class)).isZero();
    return record.getValue().getValue();
  }

  static EventProperties defaultProperties() {
    return new Binder(new MapConfigurationPropertySource(Map.of()))
        .bindOrCreate("events", EventProperties.class);
  }
}
