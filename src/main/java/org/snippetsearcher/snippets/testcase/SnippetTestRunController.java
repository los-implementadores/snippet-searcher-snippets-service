package org.snippetsearcher.snippets.testcase;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.language.TestRunResult;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.MediaType;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Runs a test case and shows its output as it is printed (US 9), as Server-Sent Events:
 *
 * <pre>
 * event:output    data:{"line": "N?"}                              one per printed line
 * event:finished  data:{"result": "success|fail", "outputs": [...], "error": "..."}   last one
 * event:error     data:{"detail": "..."}                           instead of finished, if the
 *                                                                  language service fails
 * </pre>
 *
 * <p>Access and the one-run-per-user rule are checked before the stream opens, so they still answer
 * {@code 404} and {@code 409} as problem details.
 */
@RestController
public class SnippetTestRunController {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetTestRunController.class);

  private final SnippetTestRunService service;
  private final TestRunProperties properties;
  private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor();

  /**
   * The run blocks its thread until it ends, so each one gets its own (virtual) thread. It carries
   * the caller's security context, so the call to the language service forwards their token.
   */
  private final ExecutorService executor =
      new DelegatingSecurityContextExecutorService(Executors.newVirtualThreadPerTaskExecutor());

  public SnippetTestRunController(SnippetTestRunService service, TestRunProperties properties) {
    this.service = service;
    this.properties = properties;
  }

  @PostMapping(
      value = "/snippets/{snippetId}/tests/{testCaseId}/run",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter run(
      @AuthenticationPrincipal Jwt user,
      @PathVariable UUID snippetId,
      @PathVariable UUID testCaseId) {
    SnippetTestRunService.TestRun run = service.start(user.getSubject(), snippetId, testCaseId);
    SseEmitter emitter = new SseEmitter(properties.timeout().toMillis());
    FutureTask<Void> worker = new FutureTask<>(() -> runAndSend(run, emitter), null);
    Runnable cancel =
        () -> {
          try {
            run.cancel();
          } finally {
            worker.cancel(true);
          }
        };
    var deadline =
        deadlines.schedule(
            () -> {
              try {
                cancel.run();
              } finally {
                emitter.complete();
              }
            },
            properties.timeout().toMillis(),
            TimeUnit.MILLISECONDS);
    emitter.onTimeout(cancel);
    emitter.onError(error -> cancel.run());
    emitter.onCompletion(
        () -> {
          deadline.cancel(false);
          cancel.run();
        });
    try {
      executor.execute(worker);
    } catch (RuntimeException e) {
      deadline.cancel(false);
      run.cancel();
      throw e;
    }
    return emitter;
  }

  @PreDestroy
  void shutdown() {
    deadlines.shutdownNow();
    executor.shutdownNow();
  }

  private static void runAndSend(SnippetTestRunService.TestRun run, SseEmitter emitter) {
    try {
      TestRunResult result = run.execute(line -> send(emitter, "output", new OutputEvent(line)));
      send(emitter, "finished", result);
      emitter.complete();
    } catch (DownstreamServiceException e) {
      LOGGER.error("Test run failed in the language service", e);
      sendErrorAndComplete(emitter, e.getMessage());
    } catch (UncheckedIOException e) {
      // The user left: the run was abandoned and there is no one to tell
      emitter.complete();
    } catch (RuntimeException e) {
      LOGGER.error("Test run failed", e);
      sendErrorAndComplete(emitter, "The test could not be run");
    }
  }

  private static void sendErrorAndComplete(SseEmitter emitter, String detail) {
    try {
      send(emitter, "error", Map.of("detail", detail));
      emitter.complete();
    } catch (UncheckedIOException gone) {
      emitter.complete();
    }
  }

  private static void send(SseEmitter emitter, String event, Object data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    } catch (IOException e) {
      throw new UncheckedIOException("The client is gone", e);
    }
  }

  /** One line the snippet printed. */
  record OutputEvent(String line) {}
}
