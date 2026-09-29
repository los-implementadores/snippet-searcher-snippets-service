package org.snippetsearcher.snippets.snippet;

/** Listing filters. Null fields do not filter. */
public record SnippetFilter(
    SnippetRelation relation, String name, String language, ComplianceStatus compliance) {

  public SnippetFilter {
    relation = relation == null ? SnippetRelation.ALL : relation;
  }
}
