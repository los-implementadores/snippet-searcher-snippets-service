package org.snippetsearcher.snippets.snippet;

/** Everything that describes a snippet except its content and ownership. */
public record SnippetMetadata(String name, String description, String language, String version) {

  SnippetMetadata withLanguage(String canonicalLanguage) {
    return new SnippetMetadata(name, description, canonicalLanguage, version);
  }

  /** Returns a copy where every non null field of {@code changes} replaces the current value. */
  SnippetMetadata apply(SnippetChanges changes) {
    return new SnippetMetadata(
        changes.name() == null ? name : changes.name(),
        changes.description() == null ? description : changes.description(),
        changes.language() == null ? language : changes.language(),
        changes.version() == null ? version : changes.version());
  }
}
