package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.events.UnprocessableMessageException;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.shared.ConflictException;
import org.snippetsearcher.snippets.storage.ObjectStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code format-finished} with the claim check: the language service writes the formatted version
 * to the key it received and only announces it.
 */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@ActiveProfiles("test")
@Transactional
class FormatFinishedTest {

  private static final String ANA = "auth0|ana";
  private static final String CODE = "println(\"hello\");";
  private static final String FORMATTED = "println(\"hello\");\n";
  private static final String BUCKET = "snippets";

  @Autowired private SnippetService service;
  @Autowired private SnippetRepository snippets;
  @Autowired private ObjectStorage storage;
  @Autowired private EventsProbe events;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @Test
  void formatResultForTheCurrentRevisionBecomesTheFormattedVersion() {
    UUID id = create(ANA);
    languageWrites(id, 1, FORMATTED);

    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));

    assertThat(downloadFormatted(id)).isEqualTo(FORMATTED);
    assertThat(snippets.findById(id).orElseThrow().getFormattedKey())
        .isEqualTo(id + ".formatted.1");
  }

  @Test
  void newFormattedVersionReplacesAndDeletesThePreviousOne() {
    UUID id = create(ANA);
    languageWrites(id, 1, FORMATTED);
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));
    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();
    languageWrites(id, 2, "println(\"hello\")  ;\n");

    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 2));

    assertThat(downloadFormatted(id)).isEqualTo("println(\"hello\")  ;\n");
    assertThat(blob(id + ".formatted.1")).isNull();
  }

  @Test
  void outdatedFormatResultIsDiscardedAndItsBlobDeleted() {
    UUID id = create(ANA);
    languageWrites(id, 1, FORMATTED);
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));
    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();
    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();
    languageWrites(id, 3, "third");
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 3));
    languageWrites(id, 2, "second, arrived late");

    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 2));

    assertThat(blob(id + ".formatted.2")).isNull();
    assertThat(downloadFormatted(id)).isEqualTo("third");
  }

  @Test
  void outdatedFormatResultIsNotTheFormattedVersion() {
    UUID id = create(ANA);
    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();
    languageWrites(id, 1, FORMATTED);

    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));

    assertThat(blob(id + ".formatted.1")).isNull();
    assertThatThrownBy(() -> downloadFormatted(id)).isInstanceOf(ConflictException.class);
  }

  @Test
  void stillAcceptsFormatResultsWithTheContentInline() {
    UUID id = create(ANA);

    events.receive(
        SnippetMessages.FORMAT_FINISHED,
        Map.of("snippetId", id, "revision", 1, "content", FORMATTED));

    assertThat(downloadFormatted(id)).isEqualTo(FORMATTED);
    assertThat(blob(id + ".formatted.1")).isEqualTo(FORMATTED);
  }

  @Test
  void formatResultForADeletedSnippetDeletesItsBlob() {
    UUID id = create(ANA);
    service.delete(ANA, id);
    languageWrites(id, 1, FORMATTED);

    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));

    assertThat(blob(id + ".formatted.1")).isNull();
  }

  @Test
  void deletingASnippetDeletesItsFormattedVersion() {
    UUID id = create(ANA);
    languageWrites(id, 1, FORMATTED);
    events.receive(SnippetMessages.FORMAT_FINISHED, formatFinished(id, 1));

    service.delete(ANA, id);

    assertThat(blob(id.toString())).isNull();
    assertThat(blob(id + ".formatted.1")).isNull();
  }

  @Test
  void rejectsFormatResultsWrittenSomewhereElse() {
    UUID id = create(ANA);
    storage.put(BUCKET, "someone-elses-object", FORMATTED.getBytes(StandardCharsets.UTF_8));
    Map<String, Object> elsewhere =
        Map.of(
            "snippetId",
            id,
            "revision",
            1,
            "formattedKey",
            Map.of("container", BUCKET, "key", "someone-elses-object"));

    assertThatThrownBy(() -> events.receive(SnippetMessages.FORMAT_FINISHED, elsewhere))
        .isInstanceOf(UnprocessableMessageException.class);
    assertThat(blob("someone-elses-object")).isEqualTo(FORMATTED);
  }

  @Test
  void rejectsFormatResultsWithNeitherKeyNorContent() {
    UUID id = create(ANA);

    assertThatThrownBy(
            () ->
                events.receive(
                    SnippetMessages.FORMAT_FINISHED, Map.of("snippetId", id, "revision", 1)))
        .isInstanceOf(UnprocessableMessageException.class);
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

  private String downloadFormatted(UUID id) {
    return service.download(ANA, id, true).content();
  }

  private String blob(String key) {
    return storage
        .get(BUCKET, key)
        .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
        .orElse(null);
  }

  private UUID create(String owner) {
    return service
        .create(owner, new SnippetMetadata("hello", null, "printscript", "1.1"), CODE)
        .snippet()
        .getId();
  }
}
