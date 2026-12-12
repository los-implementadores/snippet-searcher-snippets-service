package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.events.UnprocessableMessageException;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.storage.ObjectStorage;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** Messages that other services publish, delivered as the inbound consumer would. */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@ActiveProfiles("test")
@Transactional
class SnippetMessagesTest {

  private static final String ANA = "auth0|ana";
  private static final String BETO = "auth0|beto";
  private static final String CODE = "println(\"hello\");";
  private static final String BUCKET = "snippets";

  @Autowired private SnippetService service;
  @Autowired private SnippetRepository snippets;
  @MockitoSpyBean private SnippetContentStore contents;
  @Autowired private ObjectStorage storage;
  @Autowired private EventsProbe events;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @Test
  void lintRulesChangeRelintsEverySnippetOfThatOwner() {
    UUID first = create(ANA);
    UUID second = create(ANA);
    create(BETO);
    events.receive(
        SnippetMessages.LINT_FINISHED,
        Map.of("snippetId", first, "revision", 1, "violations", List.of()));

    events.receive(
        SnippetMessages.LINT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "PrintScript"));
    assertThat(events.deliverInternal()).isEmpty();

    List<EventsProbe.Published> requests = events.published(SnippetMessages.SNIPPET_NEEDS_LINT);
    assertThat(requests)
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactlyInAnyOrder(first.toString(), second.toString());
    JsonNode request = requests.get(0).payload();
    assertThat(request.get("revision").asLong()).isEqualTo(2);
    assertThat(request.get("content").asString()).isEqualTo(CODE);
    String snippetId = request.get("snippetId").asString();
    assertThat(request.get("contentKey").get("container").asString()).isEqualTo(BUCKET);
    assertThat(request.get("contentKey").get("key").asString()).isEqualTo(snippetId + ".1");
    assertThat(request.has("formattedKey")).isFalse();
    assertThat(snippets.findById(first).orElseThrow().getCompliance())
        .isEqualTo(ComplianceStatus.PENDING);
  }

  @Test
  void formatRulesChangeReformatsEverySnippetOfThatOwner() {
    UUID id = create(ANA);

    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();

    JsonNode request = events.last(SnippetMessages.SNIPPET_NEEDS_FORMAT);
    assertThat(request.get("snippetId").asString()).isEqualTo(id.toString());
    assertThat(request.get("revision").asLong()).isEqualTo(2);
    assertThat(request.get("contentKey").get("key").asString()).isEqualTo(id + ".1");
    assertThat(request.get("formattedKey").get("container").asString()).isEqualTo(BUCKET);
    assertThat(request.get("formattedKey").get("key").asString()).isEqualTo(id + ".formatted.2");
  }

  @Test
  void newParserVersionRelintsAndReformatsEverySnippetOfTheLanguage() {
    UUID first = create(ANA);
    UUID second = create(BETO);

    events.receive(
        SnippetMessages.PARSER_RELEASED, Map.of("language", "printscript", "version", "1.2"));
    events.deliverInternal();

    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactlyInAnyOrder(first.toString(), second.toString());
    List<EventsProbe.Published> formats = events.published(SnippetMessages.SNIPPET_NEEDS_FORMAT);
    assertThat(formats)
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactlyInAnyOrder(first.toString(), second.toString());
    for (EventsProbe.Published format : formats) {
      JsonNode request = format.payload();
      String snippetId = request.get("snippetId").asString();
      assertThat(request.get("revision").asLong()).isEqualTo(2);
      assertThat(request.get("contentKey").get("key").asString()).isEqualTo(snippetId + ".1");
      assertThat(request.get("formattedKey").get("container").asString()).isEqualTo(BUCKET);
      assertThat(request.get("formattedKey").get("key").asString())
          .isEqualTo(snippetId + ".formatted.2");
    }
    Snippet snippet = snippets.findById(first).orElseThrow();
    assertThat(snippet.getLintRevision()).isEqualTo(2);
    assertThat(snippet.getFormatRevision()).isEqualTo(2);
  }

  @Test
  void newParserVersionIgnoresSnippetsOfOtherLanguages() {
    Snippet other =
        snippets.save(
            new Snippet(
                UUID.randomUUID(), ANA, new SnippetMetadata("hello", null, "python", "3.12")));
    contents.save(other.getId(), 0, "print('hello')");

    events.receive(
        SnippetMessages.PARSER_RELEASED, Map.of("language", "printscript", "version", "1.2"));
    events.deliverInternal();

    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT)).isEmpty();
    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_FORMAT)).isEmpty();
  }

  @Test
  void newParserVersionSkipsSnippetsWhoseContentIsMissing() {
    UUID broken = create(ANA);
    UUID healthy = create(BETO);
    storage.delete(BUCKET, broken + ".1");

    events.receive(
        SnippetMessages.PARSER_RELEASED, Map.of("language", "printscript", "version", "1.2"));
    events.deliverInternal();

    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactly(healthy.toString());
    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_FORMAT))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactly(healthy.toString());
    assertThat(snippets.findById(broken).orElseThrow().getFormatRevision()).isEqualTo(1);
  }

  @Test
  void skipsSnippetsWhoseContentIsMissing() {
    UUID broken = create(ANA);
    UUID healthy = create(ANA);
    storage.delete(BUCKET, broken + ".1");

    events.receive(
        SnippetMessages.LINT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();

    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactly(healthy.toString());
  }

  @Test
  void bulkReprocessingOnlyRequestsOneReanalysisPerSnippet() {
    UUID first = create(ANA);
    UUID second = create(ANA);

    events.receive(
        SnippetMessages.FORMAT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));

    assertThat(events.published(SnippetMessages.SNIPPET_REANALYSIS_REQUESTED))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactlyInAnyOrder(first.toString(), second.toString());
    JsonNode request = events.last(SnippetMessages.SNIPPET_REANALYSIS_REQUESTED);
    assertThat(request.get("lint").asBoolean()).isFalse();
    assertThat(request.get("format").asBoolean()).isTrue();
    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_FORMAT)).isEmpty();
    assertThat(snippets.findById(first).orElseThrow().getFormatRevision()).isEqualTo(1);
  }

  @Test
  void aFailingSnippetOnlyHoldsBackItself() {
    UUID failing = create(ANA);
    UUID healthy = create(ANA);
    doThrow(new IllegalStateException("bucket unavailable")).when(contents).find(failing, 1);

    events.receive(
        SnippetMessages.LINT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));

    assertThat(events.deliverInternal()).containsExactly(failing.toString());
    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactly(healthy.toString());
    assertThat(snippets.findById(healthy).orElseThrow().getLintRevision()).isEqualTo(2);
  }

  @Test
  void aRetriedReanalysisDoesNotRepeatTheSnippetsAlreadyRequested() {
    UUID failing = create(ANA);
    UUID healthy = create(ANA);
    doThrow(new IllegalStateException("bucket unavailable")).when(contents).find(failing, 1);
    events.receive(
        SnippetMessages.LINT_RULES_CHANGED, Map.of("ownerId", ANA, "language", "printscript"));
    events.deliverInternal();

    doCallRealMethod().when(contents).find(failing, 1);
    assertThat(events.deliverInternal()).isEmpty();

    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT))
        .extracting(request -> request.payload().get("snippetId").asString())
        .containsExactly(healthy.toString(), failing.toString());
  }

  @Test
  void ignoresReanalysisOfDeletedSnippets() {
    Map<String, Object> request =
        Map.of("snippetId", UUID.randomUUID(), "lint", true, "format", true);

    assertThatCode(() -> events.receive(SnippetMessages.SNIPPET_REANALYSIS_REQUESTED, request))
        .doesNotThrowAnyException();
    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT)).isEmpty();
  }

  @Test
  void processesEachMessageOnce() {
    UUID id = create(ANA);
    Map<String, Object> rulesChanged = Map.of("ownerId", ANA, "language", "printscript");

    events.receive("message-1", SnippetMessages.LINT_RULES_CHANGED, rulesChanged);
    events.receive("message-1", SnippetMessages.LINT_RULES_CHANGED, rulesChanged);
    events.deliverInternal();
    events.deliverInternal();

    assertThat(events.published(SnippetMessages.SNIPPET_NEEDS_LINT)).hasSize(1);
    assertThat(snippets.findById(id).orElseThrow().getLintRevision()).isEqualTo(2);
  }

  @Test
  void ignoresResultsForDeletedSnippets() {
    Map<String, Object> result =
        Map.of("snippetId", UUID.randomUUID(), "revision", 1, "violations", List.of());

    assertThatCode(() -> events.receive(SnippetMessages.LINT_FINISHED, result))
        .doesNotThrowAnyException();
  }

  @Test
  void ignoresTypesItDoesNotReactTo() {
    assertThatCode(() -> events.receive("snippet-executed", Map.of())).doesNotThrowAnyException();
  }

  @Test
  void rejectsInvalidPayloads() {
    assertThatThrownBy(() -> events.receive(SnippetMessages.ACCESS_GRANTED, Map.of("userId", BETO)))
        .isInstanceOf(UnprocessableMessageException.class)
        .hasMessageContaining("snippetId");
    assertThatThrownBy(() -> events.receive(SnippetMessages.ACCESS_GRANTED, "not json"))
        .isInstanceOf(UnprocessableMessageException.class);
  }

  private UUID create(String owner) {
    return service
        .create(owner, new SnippetMetadata("hello", null, "printscript", "1.1"), CODE)
        .snippet()
        .getId();
  }
}
