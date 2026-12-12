package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.snippetsearcher.snippets.storage.ObjectStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The bucket is not part of the database transaction (issue #14): nothing the database points to is
 * overwritten or deleted until the commit. Unlike the other tests, these commit for real, so they
 * clean up after themselves. A commit that fails is a transaction that rolls back.
 */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@ActiveProfiles("test")
class BucketAfterCommitTest {

  private static final String OWNER = "auth0|after-commit";
  private static final String A = "println(\"A\");";
  private static final String B = "println(\"B\");";
  private static final String FORMATTED = "println(\"A\");\n";
  private static final String BUCKET = "snippets";

  @Autowired private SnippetService service;
  @Autowired private ObjectStorage storage;
  @Autowired private EventsProbe events;
  @Autowired private TransactionTemplate transaction;
  @Autowired private JdbcTemplate jdbc;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @AfterEach
  void deleteWhatWasCommitted() {
    jdbc.update("DELETE FROM snippet WHERE owner_id = ?", OWNER);
    jdbc.update("DELETE FROM outbox_message");
    jdbc.update("DELETE FROM processed_message");
  }

  @Test
  void updateThatFailsToCommitKeepsThePreviousContent() {
    UUID id = create();

    failingToCommit(() -> service.update(OWNER, id, contentChange(B)));

    assertThat(service.get(OWNER, id).content()).isEqualTo(A);
    assertThat(blob(id + ".2")).isNull();
  }

  @Test
  void updateStoresTheNewContentInItsOwnKeyAndDeletesThePreviousOne() {
    UUID id = create();

    service.update(OWNER, id, contentChange(B));

    assertThat(service.get(OWNER, id).content()).isEqualTo(B);
    assertThat(blob(id + ".2")).isEqualTo(B);
    assertThat(blob(id + ".1")).isNull();
  }

  @Test
  void deleteThatFailsToCommitKeepsTheSnippetWithItsContent() {
    UUID id = create();

    failingToCommit(() -> service.delete(OWNER, id));

    assertThat(service.get(OWNER, id).content()).isEqualTo(A);
  }

  @Test
  void deletingASnippetDeletesItsContentAndFormattedVersion() {
    UUID id = create();
    languageWrites(id, 1, FORMATTED);
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));

    service.delete(OWNER, id);

    assertThatThrownBy(() -> service.get(OWNER, id)).isInstanceOf(ResourceNotFoundException.class);
    assertThat(blob(id + ".1")).isNull();
    assertThat(blob(id + ".formatted.1")).isNull();
  }

  @Test
  void formatThatFailsToCommitKeepsThePreviousFormattedVersion() {
    UUID id = create();
    languageWrites(id, 1, FORMATTED);
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));
    reformat();
    languageWrites(id, 2, "second");

    failingToCommit(() -> events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 2)));

    assertThat(blob(id + ".formatted.1")).isEqualTo(FORMATTED);
  }

  @Test
  void newFormattedVersionReplacesAndDeletesThePreviousOne() {
    UUID id = create();
    languageWrites(id, 1, FORMATTED);
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));
    reformat();
    languageWrites(id, 2, "second");

    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 2));

    assertThat(service.download(OWNER, id, true).content()).isEqualTo("second");
    assertThat(blob(id + ".formatted.1")).isNull();
  }

  /** Runs the operation in a transaction whose commit fails. */
  private void failingToCommit(Runnable operation) {
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      operation.run();
                      throw new IllegalStateException("commit failed");
                    }))
        .hasMessage("commit failed");
  }

  private UUID create() {
    return service
        .create(OWNER, new SnippetMetadata("hello", null, "printscript", "1.1"), A)
        .snippet()
        .getId();
  }

  private void reformat() {
    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", OWNER, "language", "printscript"));
    assertThat(events.deliverInternal()).isEmpty();
  }

  private static SnippetChanges contentChange(String content) {
    return new SnippetChanges(null, null, null, null, content);
  }

  /** What the language service does: writes the formatted version to the key it received. */
  private void languageWrites(UUID id, long revision, String formatted) {
    storage.put(BUCKET, id + ".formatted." + revision, formatted.getBytes(StandardCharsets.UTF_8));
  }

  private static Map<String, Object> formatFinished(UUID id, long revision) {
    return Map.of(
        "snippetId",
        id,
        "revision",
        revision,
        "formattedKey",
        Map.of("container", BUCKET, "key", id + ".formatted." + revision));
  }

  private String blob(String key) {
    return storage
        .get(BUCKET, key)
        .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
        .orElse(null);
  }
}
