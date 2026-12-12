package org.snippetsearcher.snippets.language;

import java.util.List;
import java.util.function.Consumer;

/**
 * The only synchronous call to a language service: validating a snippet before it is saved, because
 * the user is waiting for the broken rules and an invalid snippet must never be stored. Each
 * supported language (PrintScript today) is a separate service implementing the same contract.
 *
 * <p>Lint and format go through events instead (see {@code SnippetMessages}). Running a test is the
 * other synchronous call: the user is watching the output as it comes (US 9).
 */
public interface LanguageClient {

  /** Parses the snippet. An empty list means it is valid for the given language version. */
  List<RuleViolation> validate(String content, String version);

  /**
   * Runs a test case, telling {@code onOutput} each line as soon as the snippet prints it (US 9).
   * Blocks until the run ends. If {@code onOutput} throws, the run is abandoned and the exception
   * propagates.
   *
   * @throws org.snippetsearcher.snippets.shared.DownstreamServiceException if the language service
   *     fails or the stream ends without a result
   */
  TestRunResult runTest(TestRunRequest request, Consumer<String> onOutput);

  /** Runs a test whose upstream connection can be closed when the caller leaves or times out. */
  default TestRunResult runTest(
      TestRunRequest request, Consumer<String> onOutput, RunCancellation cancellation) {
    return runTest(request, onOutput);
  }
}
