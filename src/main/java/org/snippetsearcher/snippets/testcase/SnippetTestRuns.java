package org.snippetsearcher.snippets.testcase;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.events.EventPublisher;
import org.snippetsearcher.snippets.snippet.Snippet;
import org.snippetsearcher.snippets.snippet.SnippetRepository;
import org.snippetsearcher.snippets.snippet.TestRunRequester;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs every test of a snippet automatically (US 16). Any change of the content, language or
 * version, or of the tests themselves, starts a new test revision and asks the language service to
 * run them all with {@code snippet-needs-tests}. The update never waits for it: the results arrive
 * later as {@code tests-finished}, and only those for the current revision are stored.
 */
@Service
@Transactional
public class SnippetTestRuns implements TestRunRequester {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetTestRuns.class);

  private final SnippetRepository snippets;
  private final SnippetTestCaseRepository testCases;
  private final SnippetContentStore contents;
  private final EventPublisher events;

  public SnippetTestRuns(
      SnippetRepository snippets,
      SnippetTestCaseRepository testCases,
      SnippetContentStore contents,
      EventPublisher events) {
    this.snippets = snippets;
    this.testCases = testCases;
    this.contents = contents;
    this.events = events;
  }

  /** A snippet without tests only moves to a new revision: there is nothing to run. */
  @Override
  public void requestTestRun(Snippet snippet) {
    long revision = snippet.requestTests();
    List<SnippetTestCase> tests = testCases.findBySnippetIdOrderByName(snippet.getId());
    if (tests.isEmpty()) {
      return;
    }
    events.publish(
        TestCaseMessages.SNIPPET_NEEDS_TESTS,
        new TestCaseMessages.TestsRequest(
            snippet.getId(),
            snippet.getOwnerId(),
            snippet.getLanguage(),
            snippet.getVersion(),
            contents.contentKey(snippet.getId(), snippet.getContentRevision()),
            revision,
            tests.stream()
                .map(
                    test ->
                        new TestCaseMessages.TestToRun(
                            test.getId(), test.getInputs(), test.getExpectedOutputs()))
                .toList()));
  }

  /**
   * Stores the results if they answer the snippet's current test revision. Results for an older
   * revision, for a deleted snippet or for a test that no longer exists are discarded.
   */
  public void applyResults(TestCaseMessages.TestsResult result) {
    snippets
        .findById(result.snippetId())
        .ifPresentOrElse(
            snippet -> {
              if (result.revision() != snippet.getTestRevision()) {
                LOGGER.info(
                    "Ignoring test results of snippet {} for revision {}: they are outdated",
                    snippet.getId(),
                    result.revision());
                return;
              }
              result.results().forEach(test -> record(snippet, result.revision(), test));
            },
            () -> LOGGER.info("Ignoring test results of deleted snippet {}", result.snippetId()));
  }

  private void record(Snippet snippet, long revision, TestCaseMessages.TestResult result) {
    testCases
        .findByIdAndSnippetId(result.testId(), snippet.getId())
        .ifPresentOrElse(
            test ->
                test.recordResult(
                    revision,
                    result.result() == TestCaseMessages.Outcome.SUCCESS
                        ? TestStatus.SUCCESS
                        : TestStatus.FAIL,
                    result.outputs(),
                    result.error()),
            () ->
                LOGGER.info(
                    "Ignoring result of test {} of snippet {}: it no longer exists",
                    result.testId(),
                    snippet.getId()));
  }
}
