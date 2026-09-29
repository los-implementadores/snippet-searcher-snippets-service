package org.snippetsearcher.snippets.testcase;

import java.util.List;
import java.util.UUID;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.snippetsearcher.snippets.snippet.SnippetAccessGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Test cases of a snippet. Collaborators can read them; only the owner can change them. */
@Service
@Transactional
public class SnippetTestCaseService {

  private final SnippetTestCaseRepository testCases;
  private final SnippetAccessGuard guard;

  public SnippetTestCaseService(SnippetTestCaseRepository testCases, SnippetAccessGuard guard) {
    this.testCases = testCases;
    this.guard = guard;
  }

  @Transactional(readOnly = true)
  public List<SnippetTestCase> list(String userId, UUID snippetId) {
    guard.requireReadable(snippetId, userId);
    return testCases.findBySnippetIdOrderByName(snippetId);
  }

  public SnippetTestCase create(String userId, UUID snippetId, TestCaseDefinition definition) {
    guard.requireOwned(snippetId, userId);
    return testCases.save(new SnippetTestCase(UUID.randomUUID(), snippetId, definition));
  }

  public SnippetTestCase update(
      String userId, UUID snippetId, UUID testCaseId, TestCaseDefinition definition) {
    guard.requireOwned(snippetId, userId);
    SnippetTestCase testCase = find(snippetId, testCaseId);
    testCase.redefine(definition);
    return testCases.save(testCase);
  }

  public void delete(String userId, UUID snippetId, UUID testCaseId) {
    guard.requireOwned(snippetId, userId);
    testCases.delete(find(snippetId, testCaseId));
  }

  private SnippetTestCase find(UUID snippetId, UUID testCaseId) {
    return testCases
        .findByIdAndSnippetId(testCaseId, snippetId)
        .orElseThrow(() -> new ResourceNotFoundException("Test case " + testCaseId + " not found"));
  }
}
