package org.snippetsearcher.snippets.snippet;

/**
 * Asks the language service to run every test of a snippet (US 16). The tests live in the {@code
 * testcase} module, which implements this port, so this module does not depend on it.
 */
public interface TestRunRequester {

  /**
   * Starts a new test revision of the snippet and, if it has tests, publishes them to be run. Must
   * be called inside the transaction of the change, so the request is published only if it commits.
   */
  void requestTestRun(Snippet snippet);
}
