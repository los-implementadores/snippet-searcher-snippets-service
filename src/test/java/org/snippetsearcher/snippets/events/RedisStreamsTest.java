package org.snippetsearcher.snippets.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.snippet.ComplianceStatus;
import org.snippetsearcher.snippets.snippet.SnippetMessages;
import org.snippetsearcher.snippets.snippet.SnippetMetadata;
import org.snippetsearcher.snippets.snippet.SnippetRepository;
import org.snippetsearcher.snippets.snippet.SnippetService;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** The outbox relay and the inbound consumer against a real Redis. Skipped without Docker. */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:redis-streams;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
          + "DB_CLOSE_DELAY=-1",
      "events.enabled=true",
      "events.poll-interval-ms=100",
      "events.retry-after=300ms",
      "events.max-deliveries=2",
      "events.consumer-name=test"
    })
@Import({
  FakeLanguageRegistry.class,
  RedisStreamsTest.FailingHandler.class,
  RedisStreamsTest.TraceTestConfig.class
})
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class RedisStreamsTest {

  private static final String OUT = "snippets.out";
  private static final String IN = "printscript.out";
  private static final String OTHER_IN = "permissions.out";
  private static final String DEAD = "snippets.dead";
  private static final String INTERNAL = "snippets.internal";
  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  @Autowired private SnippetService service;
  @Autowired private SnippetRepository snippets;
  @Autowired private StringRedisTemplate redis;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TracePropagation tracing;
  @MockitoBean private LanguageClient printScript;
  @MockitoSpyBean private SnippetContentStore contents;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @Test
  void relaysEventsFromTheOutboxToTheOutboundStream() {
    UUID id = createSnippet();

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(entries(OUT))
                    .anySatisfy(
                        entry -> {
                          assertThat(entry.get("type")).isEqualTo(SnippetMessages.SNIPPET_SAVED);
                          assertThat(entry.get("payload")).contains(id.toString());
                          assertThat(entry.get("id")).isNotBlank();
                          assertThat(entry.get("correlationId")).isNotBlank();
                          assertThat(entry).doesNotContainKey("traceHeaders");
                        }));
    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_message", Long.class))
                    .isZero());
  }

  @Test
  void appliesAndAcknowledgesInboundMessages() {
    UUID id = createSnippet();

    send(
        SnippetMessages.LINT_FINISHED,
        "{\"snippetId\":\"" + id + "\",\"revision\":1,\"violations\":[]}");

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(snippets.findById(id).orElseThrow().getCompliance())
                    .isEqualTo(ComplianceStatus.COMPLIANT));
    await().atMost(TIMEOUT).untilAsserted(() -> assertThat(pendingCount()).isZero());
  }

  @Test
  void consumesEveryConfiguredStream() {
    UUID id = createSnippet();

    send(
        OTHER_IN,
        SnippetMessages.ACCESS_GRANTED,
        "{\"snippetId\":\"" + id + "\",\"userId\":\"auth0|beto\"}");

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(
                        jdbc.queryForObject(
                            "SELECT COUNT(*) FROM snippet_share WHERE snippet_id = ?",
                            Long.class,
                            id))
                    .isOne());
    await().atMost(TIMEOUT).untilAsserted(() -> assertThat(pendingCount(OTHER_IN)).isZero());
  }

  @Test
  void acknowledgesMessagesItDoesNotReactTo() {
    String messageId = send("snippet-executed", "{}");
    String entryId = lastEntryId(IN);

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () -> {
              assertThat(lastDeliveredId(IN)).isEqualTo(entryId);
              assertThat(pendingCount()).isZero();
            });
    assertThat(entries(DEAD))
        .noneSatisfy(entry -> assertThat(entry.get("id")).isEqualTo(messageId));
  }

  @Test
  void movesMessagesThatCanNeverBeProcessedToTheDeadLetterStream() {
    String messageId = send(SnippetMessages.ACCESS_GRANTED, "not json");

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(entries(DEAD))
                    .anySatisfy(
                        entry -> {
                          assertThat(entry.get("id")).isEqualTo(messageId);
                          assertThat(entry.get("error")).contains("not a valid");
                          assertThat(entry.get("sourceStream")).isEqualTo(IN);
                        }));
    await().atMost(TIMEOUT).untilAsserted(() -> assertThat(pendingCount()).isZero());
  }

  /**
   * Issue #13: one snippet that keeps failing doesn't hold back the rest of a bulk reprocessing.
   */
  @Test
  void bulkReprocessingDeadLettersOnlyTheSnippetThatKeepsFailing() {
    String owner = "auth0|redis-" + UUID.randomUUID();
    List<UUID> ids =
        Stream.of("healthy", "failing")
            .map(
                name ->
                    service
                        .create(
                            owner,
                            new SnippetMetadata(name, null, "printscript", "1.1"),
                            "println(1);")
                        .snippet()
                        .getId())
            .toList();
    UUID healthy = ids.get(0);
    UUID failing = ids.get(1);
    doThrow(new IllegalStateException("bucket unavailable")).when(contents).find(failing, 1);

    send(
        SnippetMessages.LINT_RULES_CHANGED,
        "{\"ownerId\":\"" + owner + "\",\"language\":\"printscript\"}");

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () -> {
              assertThat(entries(OUT))
                  .anySatisfy(
                      entry -> {
                        assertThat(entry.get("type")).isEqualTo(SnippetMessages.SNIPPET_NEEDS_LINT);
                        assertThat(entry.get("payload")).contains(healthy.toString());
                      });
              assertThat(entries(DEAD))
                  .anySatisfy(
                      entry -> {
                        assertThat(entry.get("type"))
                            .isEqualTo(SnippetMessages.SNIPPET_REANALYSIS_REQUESTED);
                        assertThat(entry.get("payload")).contains(failing.toString());
                        assertThat(entry.get("sourceStream")).isEqualTo(INTERNAL);
                        assertThat(entry.get("error")).contains("Failed 2 times");
                      });
            });
    assertThat(entries(DEAD))
        .noneSatisfy(entry -> assertThat(entry.get("payload")).contains(healthy.toString()));
  }

  @Test
  void retriesFailedMessagesUntilMaxDeliveriesThenDeadLettersThem() {
    String messageId = send(FailingHandler.TYPE, "{}");

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(entries(DEAD))
                    .anySatisfy(
                        entry -> {
                          assertThat(entry.get("id")).isEqualTo(messageId);
                          assertThat(entry.get("error")).contains("Failed 2 times");
                        }));
    assertThat(FailingHandler.ATTEMPTS.get()).isEqualTo(2);
  }

  /**
   * Scenario 1 of issue #9: the snippet is saved inside a transaction (the test double below plays
   * the agent), and the {@code snippet-saved} it causes goes out with that transaction's headers.
   */
  @Test
  void publishesTheTraceOfTheRequestThatSavedTheSnippet() {
    String traceparent = newTraceparent();
    AtomicReference<UUID> id = new AtomicReference<>();

    tracing.continueTrace(
        "POST /snippets", Map.of("traceparent", traceparent), () -> id.set(createSnippet()));

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(entries(OUT))
                    .anySatisfy(
                        entry -> {
                          assertThat(entry.get("type")).isEqualTo(SnippetMessages.SNIPPET_SAVED);
                          assertThat(entry.get("payload")).contains(id.get().toString());
                          assertThat(entry.get("traceHeaders")).contains(traceparent);
                        }));
  }

  /**
   * Scenario 2 of issue #9: the handler runs joined to the headers of the inbound entry, so an
   * event it publishes carries the headers of that same trace.
   */
  @Test
  void carriesTheTraceFromTheInboundEntryToTheEventItCauses() {
    String traceparent = newTraceparent();
    String marker = UUID.randomUUID().toString();
    Map<String, String> fields =
        Map.of(
            "id",
            UUID.randomUUID().toString(),
            "type",
            TraceTestConfig.ECHO,
            "payload",
            "{\"marker\":\"" + marker + "\"}",
            "traceHeaders",
            "{\"traceparent\":\"" + traceparent + "\"}");
    redis.opsForStream().add(StreamRecords.newRecord().in(IN).ofMap(fields));

    await()
        .atMost(TIMEOUT)
        .untilAsserted(
            () ->
                assertThat(entries(OUT))
                    .anySatisfy(
                        entry -> {
                          assertThat(entry.get("type")).isEqualTo(TraceTestConfig.ECHOED);
                          assertThat(entry.get("payload")).contains(marker);
                          assertThat(entry.get("traceHeaders")).contains(traceparent);
                        }));
  }

  private static String newTraceparent() {
    return "00-" + UUID.randomUUID().toString().replace("-", "") + "-b7ad6b7169203331-01";
  }

  private UUID createSnippet() {
    return service
        .create(
            "auth0|redis-" + UUID.randomUUID(),
            new SnippetMetadata("hello", null, "printscript", "1.1"),
            "println(1);")
        .snippet()
        .getId();
  }

  private String send(String type, String payload) {
    return send(IN, type, payload);
  }

  private String send(String stream, String type, String payload) {
    String id = UUID.randomUUID().toString();
    redis
        .opsForStream()
        .add(
            StreamRecords.newRecord()
                .in(stream)
                .ofMap(Map.of("id", id, "type", type, "payload", payload)));
    return id;
  }

  private List<Map<String, String>> entries(String stream) {
    return redis.opsForStream().range(stream, Range.unbounded()).stream()
        .map(MapRecord::getValue)
        .map(RedisStreamsTest::asText)
        .toList();
  }

  private static Map<String, String> asText(Map<Object, Object> fields) {
    Map<String, String> text = new HashMap<>();
    fields.forEach((name, value) -> text.put(name.toString(), value.toString()));
    return text;
  }

  private String lastEntryId(String stream) {
    return redis.opsForStream().reverseRange(stream, Range.unbounded()).get(0).getId().getValue();
  }

  private String lastDeliveredId(String stream) {
    return redis.opsForStream().groups(stream).stream()
        .filter(group -> "snippets".equals(group.groupName()))
        .map(group -> group.lastDeliveredId())
        .findFirst()
        .orElse(null);
  }

  private long pendingCount() {
    return pendingCount(IN);
  }

  private long pendingCount(String stream) {
    return redis.opsForStream().pending(stream, "snippets").getTotalPendingMessages();
  }

  /** A handler that always fails, to exercise retries. */
  @TestConfiguration
  static class FailingHandler {

    static final String TYPE = "always-fails";
    static final AtomicInteger ATTEMPTS = new AtomicInteger();

    @Bean
    MessageHandler<Object> alwaysFailingHandler() {
      return MessageHandler.of(
          TYPE,
          Object.class,
          payload -> {
            ATTEMPTS.incrementAndGet();
            throw new IllegalStateException("Simulated failure");
          });
    }
  }

  /** Plays the agent, and a handler that publishes an event for every message it handles. */
  @TestConfiguration
  static class TraceTestConfig {

    static final String ECHO = "trace-echo";
    static final String ECHOED = "trace-echoed";

    /**
     * The trace work runs in is the one of its headers, and an event published meanwhile goes out
     * with them. Outside of one there are no headers, as without an agent.
     */
    @Bean
    @Primary
    TracePropagation threadTracePropagation() {
      ThreadLocal<Map<String, String>> current = ThreadLocal.withInitial(Map::of);
      return new TracePropagation() {
        @Override
        public Map<String, String> currentHeaders() {
          return current.get();
        }

        @Override
        public void continueTrace(String name, Map<String, String> headers, Runnable work) {
          current.set(headers);
          try {
            work.run();
          } finally {
            current.remove();
          }
        }
      };
    }

    @Bean
    MessageHandler<Object> traceEchoHandler(EventPublisher events) {
      return MessageHandler.of(ECHO, Object.class, payload -> events.publish(ECHOED, payload));
    }
  }
}
