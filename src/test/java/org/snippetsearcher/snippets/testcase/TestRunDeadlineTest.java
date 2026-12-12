package org.snippetsearcher.snippets.testcase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.language.TestRunResult;
import org.springframework.security.oauth2.jwt.Jwt;

class TestRunDeadlineTest {
  @Test
  void timeoutCancelsAWorkerEvenWhenTheLanguageServiceSendsNothing() throws Exception {
    SnippetTestRunService service = mock(SnippetTestRunService.class);
    SnippetTestRunService.TestRun run = mock(SnippetTestRunService.TestRun.class);
    UUID snippet = UUID.randomUUID();
    UUID test = UUID.randomUUID();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch interrupted = new CountDownLatch(1);
    when(service.start("owner", snippet, test)).thenReturn(run);
    when(run.execute(any()))
        .thenAnswer(
            call -> {
              started.countDown();
              try {
                new CountDownLatch(1).await();
              } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
              }
              return new TestRunResult("fail", List.of(), "cancelled");
            });
    SnippetTestRunController controller =
        new SnippetTestRunController(service, new TestRunProperties(Duration.ofMillis(500)));
    try {
      controller.run(
          Jwt.withTokenValue("test").header("alg", "none").subject("owner").build(), snippet, test);
      assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(interrupted.await(3, TimeUnit.SECONDS)).isTrue();
      verify(run).cancel();
    } finally {
      controller.shutdown();
    }
  }
}
