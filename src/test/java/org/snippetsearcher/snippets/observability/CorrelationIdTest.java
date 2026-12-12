package org.snippetsearcher.snippets.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Import(FakeLanguageRegistry.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CorrelationIdTest {

  private static final String UUID_PATTERN =
      "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @Test
  void theSavedSnippetEventKeepsTheCallersCorrelationId() throws Exception {
    mvc.perform(createSnippet().header(CorrelationId.HEADER, "abc"))
        .andExpect(status().isCreated())
        .andExpect(header().string(CorrelationId.HEADER, "abc"));

    assertThat(publishedCorrelationIds()).containsExactly("abc");
  }

  @Test
  void startsACorrelationIdWhenThereIsNoneAndTheEventGetsTheSameOne() throws Exception {
    String correlationId =
        mvc.perform(createSnippet())
            .andExpect(status().isCreated())
            .andExpect(header().string(CorrelationId.HEADER, matchesPattern(UUID_PATTERN)))
            .andReturn()
            .getResponse()
            .getHeader(CorrelationId.HEADER);

    assertThat(publishedCorrelationIds()).containsExactly(correlationId);
  }

  @Test
  void replacesACorrelationIdThatDoesNotLookLikeOne() throws Exception {
    mvc.perform(get("/snippets").with(jwt()).header(CorrelationId.HEADER, "fake\" level=ERROR"))
        .andExpect(header().string(CorrelationId.HEADER, matchesPattern(UUID_PATTERN)));
  }

  @Test
  void rejectedRequestsGetACorrelationIdToo() throws Exception {
    mvc.perform(get("/snippets"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(CorrelationId.HEADER, matchesPattern(UUID_PATTERN)));
  }

  private static MockHttpServletRequestBuilder createSnippet() {
    return post("/snippets")
        .with(jwt().jwt(token -> token.subject("auth0|ana")))
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            """
            {"name": "hello", "description": "a snippet", "language": "printscript",
             "version": "1.1", "content": "println(1);"}
            """);
  }

  private List<String> publishedCorrelationIds() {
    return jdbc.queryForList(
        "SELECT correlation_id FROM outbox_message WHERE type = 'snippet-saved'", String.class);
  }
}
