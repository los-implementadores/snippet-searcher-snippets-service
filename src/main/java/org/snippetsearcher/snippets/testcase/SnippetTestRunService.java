package org.snippetsearcher.snippets.testcase;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.LanguageRegistry;
import org.snippetsearcher.snippets.language.RunCancellation;
import org.snippetsearcher.snippets.language.TestRunRequest;
import org.snippetsearcher.snippets.language.TestRunResult;
import org.snippetsearcher.snippets.shared.ConflictException;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.snippetsearcher.snippets.snippet.Snippet;
import org.snippetsearcher.snippets.snippet.SnippetAccessGuard;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a test case of a snippet the caller can read (US 9): the owner and the users it was shared
 * with. The language service runs it; this service checks access, puts together the code and the
 * test, and makes sure each user runs one test at a time.
 */
@Service
public class SnippetTestRunService {

  private final SnippetTestCaseRepository testCases;
  private final SnippetAccessGuard guard;
  private final SnippetContentStore contents;
  private final LanguageRegistry languages;
  private final TestRunLock lock;
  private final TransactionTemplate readTx;

  public SnippetTestRunService(
      SnippetTestCaseRepository testCases,
      SnippetAccessGuard guard,
      SnippetContentStore contents,
      LanguageRegistry languages,
      TestRunLock lock,
      PlatformTransactionManager transactionManager) {
    this.testCases = testCases;
    this.guard = guard;
    this.contents = contents;
    this.languages = languages;
    this.lock = lock;
    this.readTx = new TransactionTemplate(transactionManager);
    this.readTx.setReadOnly(true);
  }

  /**
   * Checks access, loads everything the run needs and takes the user's turn. Nothing runs yet: the
   * caller runs it with {@link TestRun#execute}, on whatever thread it likes, and that frees the
   * turn.
   *
   * @throws ResourceNotFoundException if the caller cannot read the snippet, or it has no such test
   * @throws ConflictException if the caller is already running a test
   */
  public TestRun start(String userId, UUID snippetId, UUID testCaseId) {
    RunData data =
        readTx.execute(
            status -> {
              Snippet snippet = guard.requireReadable(snippetId, userId);
              SnippetTestCase testCase =
                  testCases
                      .findByIdAndSnippetId(testCaseId, snippetId)
                      .orElseThrow(
                          () ->
                              new ResourceNotFoundException(
                                  "Test case " + testCaseId + " not found"));
              return new RunData(
                  snippet.getLanguage(),
                  snippet.getVersion(),
                  snippet.getContentRevision(),
                  testCase.getInputs(),
                  testCase.getExpectedOutputs());
            });
    TestRunRequest request =
        new TestRunRequest(
            contents.load(snippetId, data.contentRevision()),
            data.version(),
            data.inputs(),
            data.outputs());
    LanguageClient client = languages.clientFor(data.language());
    TestRunLock.Lease lease =
        lock.tryAcquire(userId)
            .orElseThrow(
                () ->
                    new ConflictException("You are already running a test: wait for it to finish"));
    return new TestRun(client, request, lease);
  }

  private record RunData(
      String language,
      String version,
      long contentRevision,
      List<String> inputs,
      List<String> outputs) {}

  /** A test run that holds its user's turn until it ends. */
  public static final class TestRun {

    private final LanguageClient client;
    private final TestRunRequest request;
    private final TestRunLock.Lease lease;
    private final RunCancellation cancellation = new RunCancellation();
    private final AtomicBoolean released = new AtomicBoolean();

    TestRun(LanguageClient client, TestRunRequest request, TestRunLock.Lease lease) {
      this.client = client;
      this.request = request;
      this.lease = lease;
    }

    /**
     * Runs the test, telling {@code onOutput} each line as soon as the snippet prints it, and frees
     * the user's turn when it ends, however it ends.
     */
    public TestRunResult execute(Consumer<String> onOutput) {
      try {
        return client.runTest(request, onOutput, cancellation);
      } finally {
        release();
      }
    }

    /** Frees the user's turn without running, if the run could not even start. */
    public void cancel() {
      try {
        cancellation.cancel();
      } finally {
        release();
      }
    }

    private void release() {
      if (released.compareAndSet(false, true)) {
        lease.release();
      }
    }
  }
}
