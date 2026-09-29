package org.snippetsearcher.snippets.snippet;

/** Result of running the owner's lint rules on the current content of a snippet. */
public enum ComplianceStatus {
  /** Lint has not run yet (or the language service was unavailable when it had to). */
  PENDING,
  COMPLIANT,
  NOT_COMPLIANT
}
