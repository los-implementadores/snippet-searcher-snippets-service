package org.snippetsearcher.snippets.testcase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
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
import org.snippetsearcher.snippets.snippet.SnippetChanges;
import org.snippetsearcher.snippets.snippet.SnippetMessages;
import org.snippetsearcher.snippets.snippet.SnippetMetadata;
import org.snippetsearcher.snippets.snippet.SnippetService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * US 16: every change of a snippet or of its tests asks the language service to run all its tests
 * ({@code snippet-needs-tests}) without waiting, and {@code tests-finished} stores the results of
 * the current revision only.
 */
@SpringBootTest
@Import({FakeLanguageRegistry.class, EventsProbe.class})
@ActiveProfiles("test")
@Transactional
class TestRunsTest {

  private static final String ANA = "auth0|ana";

  @Autowired private SnippetService snippets;
  @Autowired private SnippetTestCaseService tests;
  @Autowired private EventsProbe events;
  @MockitoBean private LanguageClient printScript;

  private UUID snippetId;

  @BeforeEach
  void createSnippet() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
    snippetId =
        snippets
            .create(
                ANA,
                new SnippetMetadata("echo", null, "printscript", "1.1"),
                "println(readInput(\"x\"));")
            .snippet()
            .getId();
  }

  @Test
  void aSnippetWithoutTestsAsksForNothing() {
    assertThat(events.published(TestCaseMessages.SNIPPET_NEEDS_TESTS)).isEmpty();
  }

  @Test
  void addingATestRunsEveryTestOfTheSnippet() {
    UUID first = addTest("first", List.of("a"), List.of("a"));
    UUID second = addTest("second", List.of("b"), List.of("b"));

    JsonNode request = events.last(TestCaseMessages.SNIPPET_NEEDS_TESTS);
    assertThat(request.get("snippetId").asString()).isEqualTo(snippetId.toString());
    assertThat(request.get("ownerId").asString()).isEqualTo(ANA);
    assertThat(request.get("language").asString()).isEqualTo("printscript");
    assertThat(request.get("version").asString()).isEqualTo("1.1");
    assertThat(request.get("contentKey").get("key").asString()).isEqualTo(snippetId + ".1");
    assertThat(request.get("revision").asLong()).isEqualTo(2);
    assertThat(request.get("tests")).hasSize(2);
    assertThat(request.get("tests").get(0).get("testId").asString()).isEqualTo(first.toString());
    assertThat(request.get("tests").get(0).get("inputs").get(0).asString()).isEqualTo("a");
    assertThat(request.get("tests").get(1).get("testId").asString()).isEqualTo(second.toString());
    assertThat(request.get("tests").get(1).get("expectedOutputs").get(0).asString()).isEqualTo("b");
  }

  @Test
  void changingTheContentRunsTheTestsAgainAndTheyArePendingUntilTheResultArrives() {
    UUID passes = addTest("passes", List.of("a"), List.of("a"));
    UUID fails = addTest("fails", List.of("b"), List.of("c"));

    snippets.update(
        ANA, snippetId, new SnippetChanges(null, null, null, null, "println(readInput(\"y\"));"));

    JsonNode request = events.last(TestCaseMessages.SNIPPET_NEEDS_TESTS);
    long revision = request.get("revision").asLong();
    assertThat(revision).isEqualTo(3);
    assertThat(statuses()).containsOnly(TestStatus.PENDING);

    events.receive(
        TestCaseMessages.TESTS_FINISHED,
        testsFinished(
            revision,
            List.of(
                result(passes, "success", List.of("y", "a"), null),
                result(
                    fails, "fail", List.of("y", "b"), "Output 2: expected \"c\" but got \"b\""))));

    List<TestCaseResponse> listed = tests.list(ANA, snippetId);
    TestCaseResponse failed = byId(listed, fails);
    assertThat(byId(listed, passes).status()).isEqualTo(TestStatus.SUCCESS);
    assertThat(byId(listed, passes).error()).isNull();
    assertThat(failed.status()).isEqualTo(TestStatus.FAIL);
    assertThat(failed.actualOutputs()).containsExactly("y", "b");
    assertThat(failed.error()).isEqualTo("Output 2: expected \"c\" but got \"b\"");
  }

  @Test
  void renamingTheSnippetDoesNotRunTheTests() {
    addTest("passes", List.of("a"), List.of("a"));
    int before = events.published(TestCaseMessages.SNIPPET_NEEDS_TESTS).size();

    snippets.update(ANA, snippetId, new SnippetChanges("renamed", null, null, null, null));

    assertThat(events.published(TestCaseMessages.SNIPPET_NEEDS_TESTS)).hasSize(before);
  }

  @Test
  void resultsOfAnOlderRevisionAreDiscarded() {
    UUID test = addTest("passes", List.of("a"), List.of("a"));
    long first = events.last(TestCaseMessages.SNIPPET_NEEDS_TESTS).get("revision").asLong();
    snippets.update(
        ANA, snippetId, new SnippetChanges(null, null, null, null, "println(\"other\");"));

    events.receive(
        TestCaseMessages.TESTS_FINISHED,
        testsFinished(first, List.of(result(test, "success", List.of("a"), null))));

    assertThat(statuses()).containsExactly(TestStatus.PENDING);
  }

  @Test
  void aResultStopsCountingWhenTheTestsChangeAgain() {
    UUID test = addTest("passes", List.of("a"), List.of("a"));
    long revision = events.last(TestCaseMessages.SNIPPET_NEEDS_TESTS).get("revision").asLong();
    events.receive(
        TestCaseMessages.TESTS_FINISHED,
        testsFinished(revision, List.of(result(test, "success", List.of("a"), null))));
    assertThat(statuses()).containsExactly(TestStatus.SUCCESS);

    addTest("another", List.of(), List.of());

    assertThat(statuses()).containsOnly(TestStatus.PENDING);
  }

  @Test
  void parserReleasedRunsTheTestsAgain() {
    addTest("passes", List.of("a"), List.of("a"));
    int before = events.published(TestCaseMessages.SNIPPET_NEEDS_TESTS).size();

    events.receive(
        SnippetMessages.PARSER_RELEASED, Map.of("language", "printscript", "version", "2.0.1"));

    assertThat(events.deliverInternal()).isEmpty();
    assertThat(events.published(TestCaseMessages.SNIPPET_NEEDS_TESTS)).hasSize(before + 1);
  }

  @Test
  void resultsOfADeletedSnippetOrTestAreIgnored() {
    UUID test = addTest("passes", List.of("a"), List.of("a"));
    long revision = events.last(TestCaseMessages.SNIPPET_NEEDS_TESTS).get("revision").asLong();

    events.receive(
        TestCaseMessages.TESTS_FINISHED,
        testsFinished(
            revision,
            List.of(
                result(UUID.randomUUID(), "success", List.of(), null),
                result(test, "success", List.of("a"), null))));
    snippets.delete(ANA, snippetId);
    events.receive(
        TestCaseMessages.TESTS_FINISHED,
        testsFinished(revision, List.of(result(test, "fail", List.of(), "boom"))));

    assertThat(events.published(TestCaseMessages.SNIPPET_NEEDS_TESTS)).isNotEmpty();
  }

  @Test
  void aResultWithoutRevisionIsUnprocessable() {
    Map<String, Object> payload = Map.of("snippetId", snippetId, "results", List.of());

    assertThatThrownBy(() -> events.receive(TestCaseMessages.TESTS_FINISHED, payload))
        .isInstanceOf(UnprocessableMessageException.class);
  }

  private UUID addTest(String name, List<String> inputs, List<String> expected) {
    return tests.create(ANA, snippetId, new TestCaseDefinition(name, inputs, expected)).id();
  }

  private List<TestStatus> statuses() {
    return tests.list(ANA, snippetId).stream().map(TestCaseResponse::status).toList();
  }

  private static TestCaseResponse byId(List<TestCaseResponse> listed, UUID id) {
    return listed.stream().filter(test -> test.id().equals(id)).findFirst().orElseThrow();
  }

  private Map<String, Object> testsFinished(long revision, List<Map<String, Object>> results) {
    return Map.of("snippetId", snippetId, "revision", revision, "results", results);
  }

  private static Map<String, Object> result(
      UUID testId, String outcome, List<String> outputs, String error) {
    return error == null
        ? Map.of("testId", testId, "result", outcome, "outputs", outputs)
        : Map.of("testId", testId, "result", outcome, "outputs", outputs, "error", error);
  }
}
