package org.snippetsearcher.snippets.snippet;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.snippetsearcher.snippets.language.RuleViolation;

/** A lint rule the stored snippet content breaks. */
@Embeddable
public record LintViolation(
    @Column(name = "rule_name", nullable = false) String rule,
    @Column(name = "message", length = 1000) String message,
    @Column(name = "line_number", nullable = false) int line,
    @Column(name = "column_number", nullable = false) int column) {

  static LintViolation from(RuleViolation violation) {
    return new LintViolation(
        violation.rule(), violation.message(), violation.line(), violation.column());
  }
}
