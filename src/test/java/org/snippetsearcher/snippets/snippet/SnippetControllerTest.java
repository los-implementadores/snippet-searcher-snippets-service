package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.RuleViolation;
import org.snippetsearcher.snippets.shared.BadRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SnippetControllerTest {

  private static final String OWNER = "auth0|owner";
  private static final String CODE = "println(\"hello\");";

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private EventsProbe events;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
  }

  @Test
  void rejectsAnonymousCallers() throws Exception {
    mvc.perform(get("/snippets")).andExpect(status().isUnauthorized());
  }

  @Test
  void createsSnippetFromEditorWithLintPending() throws Exception {
    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "PrintScript", "1.1", CODE)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.language").value("printscript"))
        .andExpect(jsonPath("$.ownerId").value(OWNER))
        .andExpect(jsonPath("$.compliance").value("PENDING"))
        .andExpect(jsonPath("$.content").value(CODE));
  }

  @Test
  void publishesSnippetSavedWithEverythingTheAnalysisNeeds() throws Exception {
    UUID id = createSnippet("hello");

    JsonNode saved = events.last(SnippetMessages.SNIPPET_SAVED);
    assertThat(saved.get("snippetId").asString()).isEqualTo(id.toString());
    assertThat(saved.get("ownerId").asString()).isEqualTo(OWNER);
    assertThat(saved.get("language").asString()).isEqualTo("printscript");
    assertThat(saved.get("version").asString()).isEqualTo("1.1");
    assertThat(saved.get("content").asString()).isEqualTo(CODE);
    assertThat(saved.get("contentKey").get("container").asString()).isEqualTo("snippets");
    assertThat(saved.get("contentKey").get("key").asString()).isEqualTo(id.toString());
    assertThat(saved.get("formattedKey").get("container").asString()).isEqualTo("snippets");
    assertThat(saved.get("formattedKey").get("key").asString()).isEqualTo(id + ".formatted.1");
    assertThat(saved.get("lintRevision").asLong()).isEqualTo(1);
    assertThat(saved.get("formatRevision").asLong()).isEqualTo(1);
  }

  @Test
  void createsSnippetFromFile() throws Exception {
    mvc.perform(
            multipart("/snippets")
                .file(new MockMultipartFile("file", "hello.ps", "text/plain", CODE.getBytes()))
                .param("name", "hello")
                .param("language", "printscript")
                .param("version", "1.0")
                .with(as(OWNER)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.content").value(CODE));
  }

  @Test
  void rejectsInvalidSnippetWithRuleLineAndColumn() throws Exception {
    when(printScript.validate(anyString(), anyString()))
        .thenReturn(List.of(new RuleViolation("missing-semicolon", "Expected ';'", 1, 17)));

    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("broken", "printscript", "1.1", "println(1)")))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.violations[0].rule").value("missing-semicolon"))
        .andExpect(jsonPath("$.violations[0].line").value(1))
        .andExpect(jsonPath("$.violations[0].column").value(17));
    assertThat(events.published(SnippetMessages.SNIPPET_SAVED)).isEmpty();
  }

  @Test
  void rejectsUnsupportedLanguage() throws Exception {
    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "cobol", "1.0", CODE)))
        .andExpect(status().isBadRequest());
    assertThat(events.published(SnippetMessages.SNIPPET_SAVED)).isEmpty();
  }

  @Test
  void acceptsAnyVersionTheLanguageServiceAccepts() throws Exception {
    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "printscript", "1.2", CODE)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.version").value("1.2"));
    verify(printScript).validate(CODE, "1.2");
  }

  @Test
  void passesOnTheLanguageServiceRejectionOfTheVersion() throws Exception {
    when(printScript.validate(anyString(), eq("9.9")))
        .thenThrow(new BadRequestException("Unsupported version: 9.9"));

    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "printscript", "9.9", CODE)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("Unsupported version: 9.9"));
    assertThat(events.published(SnippetMessages.SNIPPET_SAVED)).isEmpty();
  }

  @Test
  void storesLintViolationsFromTheResult() throws Exception {
    UUID id = createSnippet("hello");

    events.receive(
        SnippetMessages.LINT_FINISHED,
        Map.of(
            "snippetId",
            id,
            "revision",
            1,
            "violations",
            List.of(new RuleViolation("camel-case", "Use camelCase", 2, 5))));

    mvc.perform(get("/snippets/{id}", id).with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.compliance").value("NOT_COMPLIANT"))
        .andExpect(jsonPath("$.lintViolations[0].rule").value("camel-case"))
        .andExpect(jsonPath("$.lintViolations[0].line").value(2));
  }

  @Test
  void ignoresLintResultsForOutdatedContent() throws Exception {
    UUID id = createSnippet("hello");
    updateContent(id, "let a: number = 1;");

    events.receive(
        SnippetMessages.LINT_FINISHED,
        Map.of("snippetId", id, "revision", 1, "violations", List.of()));

    mvc.perform(get("/snippets/{id}", id).with(as(OWNER)))
        .andExpect(jsonPath("$.compliance").value("PENDING"));

    events.receive(
        SnippetMessages.LINT_FINISHED,
        Map.of("snippetId", id, "revision", 2, "violations", List.of()));

    mvc.perform(get("/snippets/{id}", id).with(as(OWNER)))
        .andExpect(jsonPath("$.compliance").value("COMPLIANT"));
  }

  @Test
  void ownerUpdatesContentFromFile() throws Exception {
    UUID id = createSnippet("hello");

    mvc.perform(
            multipart(HttpMethod.PUT, "/snippets/{id}", id)
                .file(
                    new MockMultipartFile(
                        "file", "hello.ps", "text/plain", "let a = 1;".getBytes()))
                .param("description", "updated")
                .with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("hello"))
        .andExpect(jsonPath("$.description").value("updated"))
        .andExpect(jsonPath("$.content").value("let a = 1;"))
        .andExpect(jsonPath("$.compliance").value("PENDING"));

    JsonNode saved = events.last(SnippetMessages.SNIPPET_SAVED);
    assertThat(saved.get("content").asString()).isEqualTo("let a = 1;");
    assertThat(saved.get("lintRevision").asLong()).isEqualTo(2);
  }

  @Test
  void renamingNeitherValidatesNorAnalyzesAgain() throws Exception {
    UUID id = createSnippet("hello");

    mvc.perform(
            put("/snippets/{id}", id)
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"renamed\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("renamed"))
        .andExpect(jsonPath("$.content").value(CODE));

    verify(printScript, times(1)).validate(anyString(), anyString());
    assertThat(events.published(SnippetMessages.SNIPPET_SAVED)).hasSize(1);
  }

  private void updateContent(UUID id, String content) throws Exception {
    mvc.perform(
            put("/snippets/{id}", id)
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("content", content))))
        .andExpect(status().isOk());
  }

  private UUID createSnippet(String name) throws Exception {
    String body =
        mvc.perform(
                post("/snippets")
                    .with(as(OWNER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(createBody(name, "printscript", "1.1", CODE)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode created = json.readTree(body);
    return UUID.fromString(created.get("id").asString());
  }

  private String createBody(String name, String language, String version, String content)
      throws Exception {
    return json.writeValueAsString(
        new SnippetRequests.Create(name, "a snippet", language, version, content));
  }

  private static RequestPostProcessor as(String userId) {
    return jwt().jwt(token -> token.subject(userId));
  }
}
