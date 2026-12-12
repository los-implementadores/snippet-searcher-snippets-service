package org.snippetsearcher.snippets.language;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * How a test case ended, as the language service answers it and the UI shows it.
 *
 * @param result {@code success} or {@code fail}
 * @param outputs what the snippet printed, up to the end or to the error
 * @param error why it failed; absent on success
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TestRunResult(String result, List<String> outputs, String error) {

  public TestRunResult {
    outputs = outputs == null ? List.of() : List.copyOf(outputs);
  }
}
