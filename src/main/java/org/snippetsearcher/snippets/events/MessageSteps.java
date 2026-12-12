package org.snippetsearcher.snippets.events;

import java.util.Collection;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a message that touches many items (every snippet of an owner, every snippet of a language)
 * as one transaction per item, so a failure in one item doesn't undo the others.
 *
 * <p>Each item that succeeds is recorded as a step of the message ({@code messageId/itemKey}) in
 * its own transaction. If any item fails the message fails too and is retried later: the retry
 * skips the steps already recorded and only processes the items that are still missing.
 */
@Component
public class MessageSteps {

  private static final Logger LOGGER = LoggerFactory.getLogger(MessageSteps.class);

  private final ProcessedMessages processed;
  private final TransactionTemplate transactions;

  MessageSteps(ProcessedMessages processed, TransactionTemplate transactions) {
    this.processed = processed;
    this.transactions = transactions;
  }

  /**
   * Applies {@code step} to every item, each in a transaction of its own, skipping the items this
   * message already processed.
   *
   * @throws StepsFailedException if any item failed, after trying all the others
   */
  public <T> void runEach(
      String messageId, Collection<T> items, Function<T, String> key, Consumer<T> step) {
    int failed = 0;
    RuntimeException firstFailure = null;
    for (T item : items) {
      String stepId = messageId + "/" + key.apply(item);
      try {
        transactions.executeWithoutResult(status -> runOnce(stepId, item, step));
      } catch (RuntimeException e) {
        LOGGER.warn("Step {} failed, it will be retried with the message", stepId, e);
        failed++;
        if (firstFailure == null) {
          firstFailure = e;
        }
      }
    }
    if (firstFailure != null) {
      throw new StepsFailedException(
          failed + " of " + items.size() + " steps of message " + messageId + " failed",
          firstFailure);
    }
  }

  private <T> void runOnce(String stepId, T item, Consumer<T> step) {
    if (processed.contains(stepId)) {
      LOGGER.debug("Skipping step {}: already processed", stepId);
      return;
    }
    step.accept(item);
    processed.record(stepId);
  }

  /** Some items failed: the message is retried and only those are processed again. */
  public static class StepsFailedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    StepsFailedException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
