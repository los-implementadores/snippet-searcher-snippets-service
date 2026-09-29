package org.snippetsearcher.snippets.testcase;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.permission.Permission;
import org.snippetsearcher.snippets.permission.PermissionClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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
class SnippetTestCaseControllerTest {

  private static final String OWNER = "auth0|owner";
  private static final String COLLABORATOR = "auth0|collaborator";

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @MockitoBean private PermissionClient permissions;
  @MockitoBean private LanguageClient printScript;

  private UUID snippetId;

  @BeforeEach
  void createSnippet() throws Exception {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
    when(printScript.lint(anyString(), anyString(), anyString())).thenReturn(List.of());
    String body =
        mvc.perform(
                post("/snippets")
                    .with(as(OWNER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"name\":\"echo\",\"language\":\"printscript\",\"version\":\"1.1\","
                            + "\"content\":\"println(readInput(\\\"x\\\"));\"}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    snippetId = UUID.fromString(json.readTree(body).get("id").asText());
    when(permissions.hasPermission(snippetId, COLLABORATOR, Permission.READ)).thenReturn(true);
  }

  @Test
  void ownerManagesTestCases() throws Exception {
    UUID testId = createTest("echoes input", List.of("a", "b"), List.of("a"));

    mvc.perform(
            put("/snippets/{s}/tests/{t}", snippetId, testId)
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("echoes input", List.of("z"), List.of("z"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.inputs", contains("z")));

    mvc.perform(get("/snippets/{s}/tests", snippetId).with(as(OWNER)))
        .andExpect(jsonPath("$", hasSize(1)))
        .andExpect(jsonPath("$[0].expectedOutputs", contains("z")));

    mvc.perform(delete("/snippets/{s}/tests/{t}", snippetId, testId).with(as(OWNER)))
        .andExpect(status().isNoContent());
    mvc.perform(get("/snippets/{s}/tests", snippetId).with(as(OWNER)))
        .andExpect(jsonPath("$", hasSize(0)));
  }

  @Test
  void keepsInputAndOutputOrder() throws Exception {
    createTest("ordered", List.of("3", "1", "2"), List.of("c", "a", "b"));

    mvc.perform(get("/snippets/{s}/tests", snippetId).with(as(OWNER)))
        .andExpect(jsonPath("$[0].inputs", contains("3", "1", "2")))
        .andExpect(jsonPath("$[0].expectedOutputs", contains("c", "a", "b")));
  }

  @Test
  void collaboratorReadsButCannotWrite() throws Exception {
    createTest("visible", List.of(), List.of("x"));

    mvc.perform(get("/snippets/{s}/tests", snippetId).with(as(COLLABORATOR)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(1)));
    mvc.perform(
            post("/snippets/{s}/tests", snippetId)
                .with(as(COLLABORATOR))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("nope", List.of(), List.of())))
        .andExpect(status().isForbidden());
  }

  @Test
  void deletingSnippetDeletesItsTests() throws Exception {
    createTest("gone", List.of("1"), List.of("1"));

    mvc.perform(delete("/snippets/{s}", snippetId).with(as(OWNER)))
        .andExpect(status().isNoContent());
    mvc.perform(get("/snippets/{s}/tests", snippetId).with(as(OWNER)))
        .andExpect(status().isNotFound());
  }

  @Test
  void rejectsTestWithoutName() throws Exception {
    mvc.perform(
            post("/snippets/{s}/tests", snippetId)
                .with(as(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("", List.of(), List.of())))
        .andExpect(status().isBadRequest());
  }

  private UUID createTest(String name, List<String> inputs, List<String> outputs) throws Exception {
    String response =
        mvc.perform(
                post("/snippets/{s}/tests", snippetId)
                    .with(as(OWNER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body(name, inputs, outputs)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return UUID.fromString(json.readTree(response).get("id").asText());
  }

  private String body(String name, List<String> inputs, List<String> outputs) throws Exception {
    return json.writeValueAsString(new TestCaseDefinition(name, inputs, outputs));
  }

  private static RequestPostProcessor as(String userId) {
    return jwt().jwt(token -> token.subject(userId));
  }
}
