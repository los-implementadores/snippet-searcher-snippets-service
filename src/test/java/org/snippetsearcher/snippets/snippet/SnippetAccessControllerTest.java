package org.snippetsearcher.snippets.snippet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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
class SnippetAccessControllerTest {

  private static final String OWNER = "auth0|owner";
  private static final String OTHER = "auth0|other";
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
  void hidesSnippetsFromUsersWithoutPermission() throws Exception {
    UUID id = createSnippet("hello");

    mvc.perform(get("/snippets/{id}", id).with(as(OTHER))).andExpect(status().isNotFound());
  }

  @Test
  void collaboratorCanReadButNotModify() throws Exception {
    UUID id = createSnippet("hello");
    share(id, OTHER);

    mvc.perform(get("/snippets/{id}", id).with(as(OTHER))).andExpect(status().isOk());
    mvc.perform(
            put("/snippets/{id}", id)
                .with(as(OTHER))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"stolen\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(delete("/snippets/{id}", id).with(as(OTHER))).andExpect(status().isForbidden());
  }

  @Test
  void sharingTwiceOrWithTheOwnerChangesNothing() throws Exception {
    UUID id = createSnippet("hello");

    share(id, OTHER);
    share(id, OTHER);
    share(id, OWNER);

    mvc.perform(get("/snippets").param("relation", "SHARED").with(as(OTHER)))
        .andExpect(jsonPath("$.content", hasSize(1)));
    mvc.perform(get("/snippets").param("relation", "SHARED").with(as(OWNER)))
        .andExpect(jsonPath("$.content", hasSize(0)));
  }

  @Test
  void listsByRelationAndFilters() throws Exception {
    createSnippet("alpha");
    createSnippet("beta");
    UUID shared = createSnippetAs(OTHER, "gamma");
    share(shared, OWNER);

    mvc.perform(get("/snippets").with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content[*].name", contains("alpha", "beta", "gamma")));
    mvc.perform(get("/snippets").param("relation", "OWNED").with(as(OWNER)))
        .andExpect(jsonPath("$.content[*].name", contains("alpha", "beta")));
    mvc.perform(get("/snippets").param("relation", "SHARED").with(as(OWNER)))
        .andExpect(jsonPath("$.content[*].name", contains("gamma")));
    mvc.perform(get("/snippets").param("name", "ET").with(as(OWNER)))
        .andExpect(jsonPath("$.content", hasSize(1)))
        .andExpect(jsonPath("$.content[0].name").value("beta"));
    mvc.perform(get("/snippets").param("sort", "name,desc").with(as(OWNER)))
        .andExpect(jsonPath("$.content[*].name", contains("gamma", "beta", "alpha")))
        .andExpect(jsonPath("$.page.totalElements").value(3));
  }

  @Test
  void rejectsSortingByUnknownField() throws Exception {
    mvc.perform(get("/snippets").param("sort", "ownerId").with(as(OWNER)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void downloadsOriginalVersion() throws Exception {
    UUID id = createSnippet("hello world");

    mvc.perform(get("/snippets/{id}/download", id).with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", containsString("hello_world.ps")))
        .andExpect(result -> assertBody(result.getResponse().getContentAsString(), CODE));
  }

  @Test
  void formattedVersionIsAvailableOnceTheFormatResultArrives() throws Exception {
    UUID id = createSnippet("hello");

    mvc.perform(get("/snippets/{id}/download", id).param("formatted", "true").with(as(OWNER)))
        .andExpect(status().isConflict());

    events.receive(
        SnippetMessages.FORMAT_FINISHED,
        Map.of("snippetId", id, "revision", 1, "content", CODE + "\n"));

    mvc.perform(get("/snippets/{id}/download", id).param("formatted", "true").with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(result -> assertBody(result.getResponse().getContentAsString(), CODE + "\n"));
    mvc.perform(get("/snippets/{id}/download", id).with(as(OWNER)))
        .andExpect(result -> assertBody(result.getResponse().getContentAsString(), CODE));
  }

  @Test
  void deletesSnippetAndPublishesIt() throws Exception {
    UUID id = createSnippet("hello");

    mvc.perform(delete("/snippets/{id}", id).with(as(OWNER))).andExpect(status().isNoContent());

    JsonNode deleted = events.last(SnippetMessages.SNIPPET_DELETED);
    assertThat(deleted.get("snippetId").asString()).isEqualTo(id.toString());
    assertThat(deleted.get("ownerId").asString()).isEqualTo(OWNER);
    mvc.perform(get("/snippets/{id}", id).with(as(OWNER))).andExpect(status().isNotFound());
  }

  @Test
  void listsSupportedLanguages() throws Exception {
    mvc.perform(get("/languages").with(as(OWNER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("printscript"))
        .andExpect(jsonPath("$[0].extension").value("ps"))
        .andExpect(jsonPath("$[0].versions").doesNotExist());
  }

  private void share(UUID snippetId, String userId) {
    events.receive(
        SnippetMessages.ACCESS_GRANTED, Map.of("snippetId", snippetId, "userId", userId));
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

  private static void assertBody(String actual, String expected) {
    if (!expected.equals(actual)) {
      throw new AssertionError("Expected body <" + expected + "> but was <" + actual + ">");
    }
  }
}
