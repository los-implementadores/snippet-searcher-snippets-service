package org.snippetsearcher.snippets.shared;

/** The request is well formed but its values are not acceptable. */
public class BadRequestException extends RuntimeException {

  public BadRequestException(String message) {
    super(message);
  }
}
