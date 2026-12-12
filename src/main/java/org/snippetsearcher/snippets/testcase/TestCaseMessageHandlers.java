package org.snippetsearcher.snippets.testcase;

import org.snippetsearcher.snippets.events.MessageHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Messages about test cases that this service understands. */
@Configuration
class TestCaseMessageHandlers {

  @Bean
  MessageHandler<TestCaseMessages.TestsResult> testsFinishedHandler(SnippetTestRuns runs) {
    return MessageHandler.of(
        TestCaseMessages.TESTS_FINISHED, TestCaseMessages.TestsResult.class, runs::applyResults);
  }
}
