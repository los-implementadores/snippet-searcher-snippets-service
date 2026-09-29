package org.snippetsearcher.snippets.shared;

/** The caller can see the resource but is not allowed to perform the operation on it. */
public class ForbiddenOperationException extends RuntimeException {

  public ForbiddenOperationException(String message) {
    super(message);
  }
}
