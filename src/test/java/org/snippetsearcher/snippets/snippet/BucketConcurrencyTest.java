package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(FakeLanguageRegistry.class)
@ActiveProfiles("test")
class BucketConcurrencyTest {
  @Autowired SnippetService service;
  @Autowired PlatformTransactionManager manager;
  @MockitoBean LanguageClient language;

  @Test
  void rollbackOfAStaleUpdateMustNotDeleteTheCommittedContent() {
    when(language.validate(anyString(), anyString())).thenReturn(List.of());
    var id =
        service
            .create(
                "review-owner",
                new SnippetMetadata("initial", null, "printscript", "1.1"),
                "println(0);")
            .snippet()
            .getId();
    var independent = new TransactionTemplate(manager);
    independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    when(language.validate("println(2);", "1.1"))
        .thenAnswer(
            invocation -> {
              independent.executeWithoutResult(
                  status ->
                      service.update(
                          "review-owner",
                          id,
                          new SnippetChanges(null, null, null, null, "println(1);")));
              return List.of();
            });
    assertThatThrownBy(
            () ->
                new TransactionTemplate(manager)
                    .executeWithoutResult(
                        status -> {
                          service.update(
                              "review-owner",
                              id,
                              new SnippetChanges(null, null, null, null, "println(2);"));
                          throw new IllegalStateException("rollback");
                        }))
        .isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
    assertThat(service.get("review-owner", id).content()).isEqualTo("println(1);");
  }
}
