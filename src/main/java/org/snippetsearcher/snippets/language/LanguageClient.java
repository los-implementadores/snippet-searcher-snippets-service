package org.snippetsearcher.snippets.language;

import java.util.List;

/**
 * Operations every language service must offer. Each supported language (PrintScript today) is a
 * separate service implementing the same HTTP contract; the snippets service talks to it through
 * this port.
 */
public interface LanguageClient {

  /** Parses the snippet. An empty list means it is valid for the given language version. */
  List<RuleViolation> validate(String content, String version);

  /** Runs the lint rules configured by the snippet owner. */
  List<RuleViolation> lint(String content, String version, String ownerId);

  /** Applies the format rules configured by the snippet owner. */
  String format(String content, String version, String ownerId);
}
