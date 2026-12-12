package org.snippetsearcher.snippets.testcase;

import java.util.List;
import java.util.UUID;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.snippetsearcher.snippets.snippet.Snippet;
import org.snippetsearcher.snippets.snippet.SnippetAccessGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Test cases of a snippet. Collaborators can read them; only the owner can change them. Every
 * change runs all the tests of the snippet again (US 16): the response does not wait for them, so
 * the tests come back pending.
 */
@Service
@Transactional
public class SnippetTestCaseService {

  private final SnippetTestCaseRepository testCases;
  private final SnippetAccessGuard guard;
  private final SnippetTestRuns runs;

  public SnippetTestCaseService(
      SnippetTestCaseRepository testCases, SnippetAccessGuard guard, SnippetTestRuns runs) {
    this.testCases = testCases;
    this.guard = guard;
    this.runs = runs;
  }

  @Transactional(readOnly = true)
  public List<TestCaseResponse> list(String userId, UUID snippetId) {
    Snippet snippet = guard.requireReadable(snippetId, userId);
    return testCases.findBySnippetIdOrderByName(snippetId).stream()
        .map(testCase -> TestCaseResponse.of(testCase, snippet.getTestRevision()))
        .toList();
  }

  public TestCaseResponse create(String userId, UUID snippetId, TestCaseDefinition definition) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    SnippetTestCase saved =
        testCases.save(new SnippetTestCase(UUID.randomUUID(), snippetId, definition));
    runs.requestTestRun(snippet);
    return TestCaseResponse.of(saved, snippet.getTestRevision());
  }

  public TestCaseResponse update(
      String userId, UUID snippetId, UUID testCaseId, TestCaseDefinition definition) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    SnippetTestCase testCase = find(snippetId, testCaseId);
    testCase.redefine(definition);
    SnippetTestCase saved = testCases.save(testCase);
    runs.requestTestRun(snippet);
    return TestCaseResponse.of(saved, snippet.getTestRevision());
  }

  public void delete(String userId, UUID snippetId, UUID testCaseId) {
    Snippet snippet = guard.requireOwned(snippetId, userId);
    testCases.delete(find(snippetId, testCaseId));
    runs.requestTestRun(snippet);
  }

  private SnippetTestCase find(UUID snippetId, UUID testCaseId) {
    return testCases
        .findByIdAndSnippetId(testCaseId, snippetId)
        .orElseThrow(() -> new ResourceNotFoundException("Test case " + testCaseId + " not found"));
  }
}
