package org.snippetsearcher.snippets.snippet;

import java.util.List;

/** A snippet together with its source code and lint violations captured inside its transaction. */
public record SnippetDetails(Snippet snippet, String content, List<LintViolation> lintViolations) {
  public SnippetDetails(Snippet snippet, String content) {
    this(snippet, content, snippet.getLintViolations());
  }

  public SnippetDetails {
    lintViolations = List.copyOf(lintViolations);
  }
}
