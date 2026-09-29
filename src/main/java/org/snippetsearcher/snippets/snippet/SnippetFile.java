package org.snippetsearcher.snippets.snippet;

/** A snippet ready to be downloaded as a file. */
public record SnippetFile(String fileName, String content) {}
