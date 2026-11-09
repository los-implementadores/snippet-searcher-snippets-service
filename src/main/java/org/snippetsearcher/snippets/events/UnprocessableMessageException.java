package org.snippetsearcher.snippets.events;

/**
 * The message can never be processed, however many times it is retried: unknown type or invalid
 * payload. It goes straight to the dead letter stream.
 */
public class UnprocessableMessageException extends RuntimeException {

  public UnprocessableMessageException(String message) {
    super(message);
  }

  public UnprocessableMessageException(String message, Throwable cause) {
    super(message, cause);
  }
}
