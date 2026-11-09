package org.snippetsearcher.snippets.snippet;

/** A partial update: null fields keep their current value. */
public record SnippetChanges(
    String name, String description, String language, String version, String content) {

  /** Whether the change has to be validated and analyzed again, or only renames or redescribes. */
  boolean affectsAnalysis() {
    return content != null || language != null || version != null;
  }
}
