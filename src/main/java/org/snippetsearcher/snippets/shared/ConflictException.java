package org.snippetsearcher.snippets.shared;

/** The resource exists but is not in a state that allows the operation yet. */
public class ConflictException extends RuntimeException {

  public ConflictException(String message) {
    super(message);
  }
}
