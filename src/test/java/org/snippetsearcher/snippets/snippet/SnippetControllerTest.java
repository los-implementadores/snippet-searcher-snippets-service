package org.snippetsearcher.snippets.snippet;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.RuleViolation;
import org.snippetsearcher.snippets.permission.PermissionClient;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Import(FakeLanguageRegistry.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SnippetControllerTest {

  private static final String OWNER = "auth0|owner";
  private static final String OTHER = "auth0|other";
  private static final String CODE = "println(\"hello\");";

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @MockitoBean private PermissionClient permissions;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void languageAcceptsEverything() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
    when(printScript.lint(anyString(), anyString(), anyString())).thenReturn(List.of());
  }

  @Test
  void rejectsAnonymousCallers() throws Exception {
    mvc.perform(get("/snippets")).andExpect(status().isUnauthorized());
  }

  @Test
  void createsSnippetFromEditor() throws Exception {
    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "PrintScript", "1.1", CODE)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.language").value("printscript"))
        .andExpect(jsonPath("$.ownerId").value(OWNER))
        .andExpect(jsonPath("$.compliance").value("COMPLIANT"))
        .andExpect(jsonPath("$.content").value(CODE));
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
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.violations[0].rule").value("missing-semicolon"))
        .andExpect(jsonPath("$.violations[0].line").value(1))
        .andExpect(jsonPath("$.violations[0].column").value(17));
  }

  @Test
  void rejectsUnsupportedLanguageVersion() throws Exception {
    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "printscript", "9.9", CODE)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void keepsLintPendingWhenLanguageServiceIsDown() throws Exception {
    when(printScript.lint(anyString(), anyString(), anyString()))
        .thenThrow(new DownstreamServiceException("down", null));

    mvc.perform(
            post("/snippets")
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody("hello", "printscript", "1.1", CODE)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.compliance").value("PENDING"));
  }

  @Test
  void storesLintViolations() throws Exception {
    when(printScript.lint(anyString(), anyString(), anyString()))
        .thenReturn(List.of(new RuleViolation("camel-case", "Use camelCase", 2, 5)));

    UUID id = createSnippet("hello");

    mvc.perform(get("/snippets/{id}", id).with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.compliance").value("NOT_COMPLIANT"))
        .andExpect(jsonPath("$.lintViolations[0].rule").value("camel-case"));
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
        .andExpect(jsonPath("$.content").value("let a = 1;"));
  }

  @Test
  void ownerUpdatesMetadataFromEditorKeepingContent() throws Exception {
    UUID id = createSnippet("hello");

    mvc.perform(
            put("/snippets/{id}", id)
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"renamed\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("renamed"))
        .andExpect(jsonPath("$.content").value(CODE));
  }

  private UUID createSnippet(String name) throws Exception {
    return createSnippetAs(OWNER, name);
  }

  private UUID createSnippetAs(String userId, String name) throws Exception {
    String body =
        mvc.perform(
                post("/snippets")
                    .with(as(userId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(createBody(name, "printscript", "1.1", CODE)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode created = json.readTree(body);
    return UUID.fromString(created.get("id").asText());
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
