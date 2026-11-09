package org.snippetsearcher.snippets.language;

import java.util.List;

/**
 * The only synchronous call to a language service: validating a snippet before it is saved, because
 * the user is waiting for the broken rules and an invalid snippet must never be stored. Each
 * supported language (PrintScript today) is a separate service implementing the same contract.
 *
 * <p>Lint, format and tests go through events instead (see {@code SnippetMessages}).
 */
public interface LanguageClient {

  /** Parses the snippet. An empty list means it is valid for the given language version. */
  List<RuleViolation> validate(String content, String version);
}
