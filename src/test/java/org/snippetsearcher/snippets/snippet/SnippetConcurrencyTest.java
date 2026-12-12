package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Two transactions that change the same snippet at once (issue #11). Unlike the other tests, these
 * commit, so every row they leave is deleted afterwards.
 */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SnippetConcurrencyTest {

  private static final String OWNER = "auth0|concurrency";
  private static final String CODE = "println(\"hello\");";

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private SnippetService service;
  @Autowired private SnippetRepository snippets;
  @Autowired private EventsProbe events;
  @Autowired private TransactionTemplate transaction;
  @Autowired private JdbcTemplate jdbc;
  @MockitoBean private LanguageClient printScript;

  private UUID id;

  @BeforeEach
  void createSnippet() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
    id =
        service
            .create(OWNER, new SnippetMetadata("hello", null, "printscript", "1.1"), CODE)
            .snippet()
            .getId();
  }

  @AfterEach
  void deleteWhatWasCommitted() {
    snippets.findById(id).ifPresent(snippet -> service.delete(OWNER, id));
    jdbc.update("DELETE FROM outbox_message");
    jdbc.update("DELETE FROM processed_message");
  }

  @Test
  void lateLintResultDoesNotOverwriteAnEditAndIsDiscardedOnRetry() {
    String messageId = UUID.randomUUID().toString();
    Map<String, Object> lintOfRevision1 =
        Map.of("snippetId", id, "revision", 1, "violations", List.of());

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      // The handler's transaction loads the snippet at revision 1...
                      snippets.findById(id).orElseThrow();
                      // ...the owner edits it meanwhile, in their own transaction...
                      CompletableFuture.runAsync(
                              () ->
                                  service.update(
                                      OWNER,
                                      id,
                                      new SnippetChanges(
                                          "edited", null, null, null, "println(2);")))
                          .join();
                      // ...and then the result of revision 1 is applied to the stale copy.
                      events.receive(messageId, SnippetMessages.LINT_FINISHED, lintOfRevision1);
                    }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    // The message was not marked as processed: its retry is discarded as outdated.
    events.receive(messageId, SnippetMessages.LINT_FINISHED, lintOfRevision1);

    Snippet snippet = snippets.findById(id).orElseThrow();
    assertThat(snippet.getName()).isEqualTo("edited");
    assertThat(snippet.getLintRevision()).isEqualTo(2);
    assertThat(snippet.getCompliance()).isEqualTo(ComplianceStatus.PENDING);
  }

  @Test
  void concurrentEditsOneSucceedsAndTheOtherGetsConflict() throws Exception {
    // Both requests load the snippet before either of them saves it.
    CyclicBarrier bothLoaded = new CyclicBarrier(2);
    when(printScript.validate(anyString(), anyString()))
        .thenAnswer(
            invocation -> {
              bothLoaded.await(10, TimeUnit.SECONDS);
              return List.of();
            });

    CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> edit("println(1);"));
    CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> edit("println(2);"));

    assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
        .containsExactlyInAnyOrder(200, 409);
    assertThat(snippets.findById(id).orElseThrow().getLintRevision()).isEqualTo(2);
  }

  private int edit(String content) {
    try {
      return mvc.perform(
              put("/snippets/{id}", id)
                  .with(jwt().jwt(token -> token.subject(OWNER)))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(json.writeValueAsString(Map.of("content", content))))
          .andReturn()
          .getResponse()
          .getStatus();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
