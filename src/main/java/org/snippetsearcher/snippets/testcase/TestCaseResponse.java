package org.snippetsearcher.snippets.testcase;

import java.util.List;
import java.util.UUID;

public record TestCaseResponse(
    UUID id, UUID snippetId, String name, List<String> inputs, List<String> expectedOutputs) {

  static TestCaseResponse of(SnippetTestCase testCase) {
    return new TestCaseResponse(
        testCase.getId(),
        testCase.getSnippetId(),
        testCase.getName(),
        testCase.getInputs(),
        testCase.getExpectedOutputs());
  }
}
