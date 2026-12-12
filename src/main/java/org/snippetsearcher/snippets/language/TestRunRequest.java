package org.snippetsearcher.snippets.language;

import java.util.List;

/**
 * A test case to run, with the code of its snippet: what the language service needs, since it does
 * not store anything.
 */
public record TestRunRequest(
    String content, String version, List<String> inputs, List<String> expectedOutputs) {

  public TestRunRequest {
    inputs = List.copyOf(inputs);
    expectedOutputs = List.copyOf(expectedOutputs);
  }
}
