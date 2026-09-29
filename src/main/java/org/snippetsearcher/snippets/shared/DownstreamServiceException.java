package org.snippetsearcher.snippets.shared;

/** A service this one depends on (permissions, language, bucket) failed or is unreachable. */
public class DownstreamServiceException extends RuntimeException {

  public DownstreamServiceException(String message, Throwable cause) {
    super(message, cause);
  }
}
