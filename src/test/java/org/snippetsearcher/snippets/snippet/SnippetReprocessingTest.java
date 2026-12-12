package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.events.MessageSteps;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Reprocessing every snippet of an owner or a language commits snippet by snippet (issue #13). Not
 * {@code @Transactional}: what matters is what each step commits, so the test cleans up after
 * itself.
 */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@ActiveProfiles("test")
class SnippetReprocessingTest {

  private static final String ANA = "auth0|ana";
  private static final String CODE = "println(\"hello\");";
  private static final Map<String, Object> ANA_RULES_CHANGED =
      Map.of("ownerId", ANA, "language", "printscript");

  @Autowired private SnippetService service;
  @Autowired private SnippetRepository snippets;
  @Autowired private EventsProbe events;
  @Autowired private JdbcTemplate jdbc;
  @MockitoSpyBean private SnippetContentStore contents;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM outbox_message");
    jdbc.update("DELETE FROM processed_message");
    jdbc.update("DELETE FROM snippet_lint_violation");
    jdbc.update("DELETE FROM snippet_share");
    jdbc.update("DELETE FROM snippet");
  }

  @Test
  void aFailingSnippetDoesNotUndoTheOthers() {
    UUID healthy = create();
    UUID failing = create();
    bucketFailsFor(failing);

    assertThatThrownBy(
            () -> events.receive("rules-1", SnippetMessages.LINT_RULES_CHANGED, ANA_RULES_CHANGED))
        .isInstanceOf(MessageSteps.StepsFailedException.class)
        .hasMessageContaining("1 of 2");

    assertThat(lintRequests()).containsExactly(healthy.toString());
    assertThat(snippets.findById(healthy).orElseThrow().getLintRevision()).isEqualTo(2);
    assertThat(snippets.findById(failing).orElseThrow().getLintRevision()).isEqualTo(1);
  }

  @Test
  void aRetryOnlyProcessesTheSnippetsThatAreStillMissing() {
    UUID healthy = create();
    UUID failing = create();
    bucketFailsFor(failing);
    assertThatThrownBy(
            () -> events.receive("rules-1", SnippetMessages.LINT_RULES_CHANGED, ANA_RULES_CHANGED))
        .isInstanceOf(MessageSteps.StepsFailedException.class);

    doCallRealMethod().when(contents).find(failing);
    events.receive("rules-1", SnippetMessages.LINT_RULES_CHANGED, ANA_RULES_CHANGED);

    assertThat(lintRequests()).containsExactly(healthy.toString(), failing.toString());
    assertThat(snippets.findById(healthy).orElseThrow().getLintRevision()).isEqualTo(2);
    assertThat(snippets.findById(failing).orElseThrow().getLintRevision()).isEqualTo(2);

    events.receive("rules-1", SnippetMessages.LINT_RULES_CHANGED, ANA_RULES_CHANGED);
    assertThat(lintRequests()).hasSize(2);
  }

  @Test
  void aNewParserVersionAlsoCommitsSnippetBySnippet() {
    UUID healthy = create();
    UUID failing = create();
    bucketFailsFor(failing);

    assertThatThrownBy(
            () ->
                events.receive(
                    "release-1",
                    SnippetMessages.PARSER_RELEASED,
                    Map.of("language", "printscript", "version", "1.2")))
        .isInstanceOf(MessageSteps.StepsFailedException.class);

    Snippet done = snippets.findById(healthy).orElseThrow();
    assertThat(done.getLintRevision()).isEqualTo(2);
    assertThat(done.getFormatRevision()).isEqualTo(2);
    assertThat(snippets.findById(failing).orElseThrow().getFormatRevision()).isEqualTo(1);
  }

  private UUID create() {
    return service
        .create(ANA, new SnippetMetadata("hello", null, "printscript", "1.1"), CODE)
        .snippet()
        .getId();
  }

  private void bucketFailsFor(UUID snippetId) {
    doThrow(new IllegalStateException("bucket unavailable")).when(contents).find(snippetId);
  }

  private List<String> lintRequests() {
    return events.published(SnippetMessages.SNIPPET_NEEDS_LINT).stream()
        .map(request -> request.payload().get("snippetId").asString())
        .toList();
  }
}
