package org.snippetsearcher.snippets.testcase;

import java.util.Optional;

/** One test run at a time per user (US 9), across every replica of the service. */
public interface TestRunLock {

  /** The lease if the user had no run going, or empty if they did. */
  Optional<Lease> tryAcquire(String userId);

  /** A user's turn to run a test. Releasing it twice does nothing. */
  interface Lease {
    void release();
  }
}
