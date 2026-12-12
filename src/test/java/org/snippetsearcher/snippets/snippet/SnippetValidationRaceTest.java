package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(FakeLanguageRegistry.class)
@ActiveProfiles("test")
class SnippetValidationRaceTest {
  @Autowired SnippetService service;
  @Autowired MockMvc mvc;
  @MockitoBean LanguageClient language;

  @Test
  void getWorksWithoutAnOuterTestTransaction() throws Exception {
    when(language.validate(anyString(), anyString())).thenReturn(List.of());
    var id =
        service
            .create(
                "review-owner",
                new SnippetMetadata("initial", null, "printscript", "1.1"),
                "println(1);")
            .snippet()
            .getId();
    var response =
        mvc.perform(get("/snippets/" + id).with(jwt().jwt(t -> t.subject("review-owner"))))
            .andReturn()
            .getResponse();
    assertThat(response.getStatus()).isEqualTo(200);
  }

  @Test
  void validationMustNotRestoreStaleMetadata() {
    when(language.validate(anyString(), anyString())).thenReturn(List.of());
    var id =
        service
            .create(
                "review-owner",
                new SnippetMetadata("initial", null, "printscript", "1.1"),
                "println(1);")
            .snippet()
            .getId();
    when(language.validate("println(2);", "1.1"))
        .thenAnswer(
            invocation -> {
              service.update(
                  "review-owner",
                  id,
                  new SnippetChanges("concurrent-name", null, null, null, null));
              return List.of();
            });
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                service.update(
                    "review-owner", id, new SnippetChanges(null, null, null, null, "println(2);")))
        .isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
    assertThat(service.get("review-owner", id).snippet().getName()).isEqualTo("concurrent-name");
  }
}
