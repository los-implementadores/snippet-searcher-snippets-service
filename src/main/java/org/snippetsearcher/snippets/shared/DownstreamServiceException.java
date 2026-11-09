package org.snippetsearcher.snippets.shared;

/** A service called synchronously (language, bucket) failed or is unreachable. */
public class DownstreamServiceException extends RuntimeException {

  public DownstreamServiceException(String message, Throwable cause) {
    super(message, cause);
  }
}
