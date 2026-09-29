package org.snippetsearcher.snippets.snippet;

/** A partial update: null fields keep their current value. */
public record SnippetChanges(
    String name, String description, String language, String version, String content) {}
