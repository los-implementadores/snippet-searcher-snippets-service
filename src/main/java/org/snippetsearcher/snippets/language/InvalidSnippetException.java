package org.snippetsearcher.snippets.language;

import java.util.List;

/** The snippet does not parse for its language version. Carries every broken rule. */
public class InvalidSnippetException extends RuntimeException {

  private final List<RuleViolation> violations;

  public InvalidSnippetException(List<RuleViolation> violations) {
    super("The snippet breaks " + violations.size() + " language rule(s)");
    this.violations = List.copyOf(violations);
  }

  public List<RuleViolation> violations() {
    return violations;
  }
}
