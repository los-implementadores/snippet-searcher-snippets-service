package org.snippetsearcher.snippets.testcase;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

/**
 * A test case and the outcome of its last automatic run (US 16).
 *
 * @param status {@code pending} until the language service runs the test for the latest change of
 *     the snippet or its tests, then {@code success} or {@code fail}
 * @param actualOutputs what the snippet printed in that run; empty while pending
 * @param error why it failed; absent on success and while pending
 */
public record TestCaseResponse(
    UUID id,
    UUID snippetId,
    String name,
    List<String> inputs,
    List<String> expectedOutputs,
    TestStatus status,
    List<String> actualOutputs,
    @JsonInclude(JsonInclude.Include.NON_NULL) String error) {

  static TestCaseResponse of(SnippetTestCase testCase, long testRevision) {
    return new TestCaseResponse(
        testCase.getId(),
        testCase.getSnippetId(),
        testCase.getName(),
        testCase.getInputs(),
        testCase.getExpectedOutputs(),
        testCase.statusAt(testRevision),
        testCase.actualOutputsAt(testRevision),
        testCase.errorAt(testRevision));
  }
}
