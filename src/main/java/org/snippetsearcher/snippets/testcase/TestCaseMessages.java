package org.snippetsearcher.snippets.testcase;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.snippetsearcher.snippets.storage.BlobKey;

/**
 * Messages of the automatic test runs (US 16). The full contract, with examples, is in the README.
 */
public final class TestCaseMessages {

  /** Published to {@code snippets.out}: the language service has to run every test of a snippet. */
  public static final String SNIPPET_NEEDS_TESTS = "snippet-needs-tests";

  /** Consumed from a language service: the results of running the tests of one revision. */
  public static final String TESTS_FINISHED = "tests-finished";

  private TestCaseMessages() {}

  /**
   * Published as {@link #SNIPPET_NEEDS_TESTS}. The code goes by reference ({@code contentKey}); the
   * tests are small and travel in the message. The result must echo {@code revision}.
   */
  public record TestsRequest(
      UUID snippetId,
      String ownerId,
      String language,
      String version,
      BlobKey contentKey,
      long revision,
      List<TestToRun> tests) {}

  /** One test to run: the inputs {@code readInput} returns and the lines expected, in order. */
  public record TestToRun(UUID testId, List<String> inputs, List<String> expectedOutputs) {}

  /** Consumed as {@link #TESTS_FINISHED}. */
  public record TestsResult(
      @NotNull UUID snippetId,
      @NotNull Long revision,
      @NotNull List<@Valid @NotNull TestResult> results) {}

  /**
   * The outcome of one test.
   *
   * @param outputs what the snippet printed, up to the end or to the error
   * @param error why it failed; absent on success
   */
  public record TestResult(
      @NotNull UUID testId, @NotNull Outcome result, List<String> outputs, String error) {

    public TestResult {
      outputs = outputs == null ? List.of() : outputs;
    }
  }

  /** {@code "success" | "fail"}, as the language service and the UI say it. */
  public enum Outcome {
    @JsonProperty("success")
    SUCCESS,
    @JsonProperty("fail")
    FAIL
  }
}
