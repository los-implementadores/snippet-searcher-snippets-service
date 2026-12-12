package org.snippetsearcher.snippets.testcase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.snippetsearcher.snippets.EventsProbe;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.InMemoryTestRunLock;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.TestRunRequest;
import org.snippetsearcher.snippets.language.TestRunResult;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.snippetsearcher.snippets.snippet.SnippetMessages;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** US 9: running a test case and seeing its output as it is printed. */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class, InMemoryTestRunLock.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SnippetTestRunControllerTest {

  private static final String OWNER = "auth0|owner";
  private static final String COLLABORATOR = "auth0|collaborator";
  private static final String STRANGER = "auth0|stranger";
  private static final String CODE = "println(readInput(\"x\"));";

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private EventsProbe events;
  @Autowired private InMemoryTestRunLock.Lock lock;
  @MockitoBean private LanguageClient printScript;

  private UUID snippetId;
  private UUID testId;

  @BeforeEach
  void createSnippetWithATest() throws Exception {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
    String snippet =
        mvc.perform(
                post("/snippets")
                    .with(as(OWNER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "name", "echo",
                                "language", "printscript",
                                "version", "1.1",
                                "content", CODE))))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    snippetId = UUID.fromString(json.readTree(snippet).get("id").asString());
    events.receive(
        SnippetMessages.ACCESS_GRANTED, Map.of("snippetId", snippetId, "userId", COLLABORATOR));
    String test =
        mvc.perform(
                post("/snippets/{s}/tests", snippetId)
                    .with(as(OWNER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            new TestCaseDefinition("echoes", List.of("a"), List.of("x", "a")))))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    testId = UUID.fromString(json.readTree(test).get("id").asString());
  }

  @Test
  void streamsEachOutputAndThenTheResult() throws Exception {
    printsAndEndsWith(new TestRunResult("success", List.of("x", "a"), null), "x", "a");

    String stream = runAndWait(OWNER);

    assertThat(stream)
        .containsSubsequence(
            "event:output",
            "{\"line\":\"x\"}",
            "event:output",
            "{\"line\":\"a\"}",
            "event:finished",
            "\"result\":\"success\"");
    assertThat(stream).doesNotContain("\"error\"");
  }

  @Test
  void sendsTheCodeAndTheTestToTheLanguageService() throws Exception {
    printsAndEndsWith(new TestRunResult("success", List.of("x", "a"), null));

    runAndWait(OWNER);

    ArgumentCaptor<TestRunRequest> sent = ArgumentCaptor.forClass(TestRunRequest.class);
    verify(printScript).runTest(sent.capture(), any(), any());
    assertThat(sent.getValue())
        .isEqualTo(new TestRunRequest(CODE, "1.1", List.of("a"), List.of("x", "a")));
  }

  @Test
  void aFailingTestEndsWithItsError() throws Exception {
    printsAndEndsWith(
        new TestRunResult("fail", List.of("x", "b"), "Output 2: expected \"a\" but got \"b\""),
        "x",
        "b");

    assertThat(runAndWait(OWNER))
        .containsSubsequence("event:finished", "\"result\":\"fail\"", "Output 2: expected");
  }

  @Test
  void aCollaboratorCanRunIt() throws Exception {
    printsAndEndsWith(new TestRunResult("success", List.of("x", "a"), null), "x", "a");

    assertThat(runAndWait(COLLABORATOR)).contains("event:finished");
  }

  @Test
  void forwardsTheCallersToken() throws Exception {
    AtomicReference<Object> caller = new AtomicReference<>();
    when(printScript.runTest(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              caller.set(SecurityContextHolder.getContext().getAuthentication());
              return new TestRunResult("success", List.of(), null);
            });

    runAndWait(COLLABORATOR);

    assertThat(caller.get())
        .isInstanceOfSatisfying(
            JwtAuthenticationToken.class,
            token -> assertThat(token.getName()).isEqualTo(COLLABORATOR));
  }

  @Test
  void someoneWithoutAccessGetsNotFound() throws Exception {
    mvc.perform(run(STRANGER, snippetId, testId))
        .andExpect(request().asyncNotStarted())
        .andExpect(status().isNotFound());

    verify(printScript, never()).runTest(any(), any(), any());
  }

  @Test
  void anUnknownTestIsNotFound() throws Exception {
    mvc.perform(run(OWNER, snippetId, UUID.randomUUID()))
        .andExpect(request().asyncNotStarted())
        .andExpect(status().isNotFound());
  }

  @Test
  void oneRunAtATimePerUser() throws Exception {
    var running = lock.tryAcquire(OWNER).orElseThrow();
    try {
      mvc.perform(run(OWNER, snippetId, testId))
          .andExpect(request().asyncNotStarted())
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("already")));
    } finally {
      running.release();
    }
    verify(printScript, never()).runTest(any(), any(), any());
  }

  @Test
  void freesTheTurnWhenTheRunEnds() throws Exception {
    printsAndEndsWith(new TestRunResult("success", List.of(), null));

    runAndWait(OWNER);

    assertThat(lock.isRunning(OWNER)).isFalse();
  }

  @Test
  void aFailureOfTheLanguageServiceEndsWithAnErrorEvent() throws Exception {
    when(printScript.runTest(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              Consumer<String> onOutput = invocation.getArgument(1);
              onOutput.accept("x");
              throw new DownstreamServiceException("Language service 'printscript' failed", null);
            });

    String stream = runAndWait(OWNER);

    assertThat(stream)
        .containsSubsequence(
            "event:output", "event:error", "Language service 'printscript' failed");
    assertThat(stream).doesNotContain("event:finished");
    assertThat(lock.isRunning(OWNER)).isFalse();
  }

  @Test
  void needsAToken() throws Exception {
    mvc.perform(
            post("/snippets/{s}/tests/{t}/run", snippetId, testId)
                .accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isUnauthorized());
  }

  private void printsAndEndsWith(TestRunResult result, String... lines) {
    when(printScript.runTest(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              Consumer<String> onOutput = invocation.getArgument(1);
              for (String line : lines) {
                onOutput.accept(line);
              }
              return result;
            });
  }

  private String runAndWait(String userId) throws Exception {
    MvcResult started =
        mvc.perform(run(userId, snippetId, testId)).andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(5_000);
    assertThat(started.getResponse().getContentType()).startsWith("text/event-stream");
    return started.getResponse().getContentAsString();
  }

  private static MockHttpServletRequestBuilder run(String userId, UUID snippet, UUID test) {
    return post("/snippets/{s}/tests/{t}/run", snippet, test)
        .with(as(userId))
        .accept(MediaType.TEXT_EVENT_STREAM);
  }

  private static RequestPostProcessor as(String userId) {
    return jwt().jwt(token -> token.subject(userId));
  }
}
