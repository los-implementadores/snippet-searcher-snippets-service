package org.snippetsearcher.snippets.snippet;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Response bodies produced by {@link SnippetController}. */
public final class SnippetResponses {

  private SnippetResponses() {}

  /** Listing row. */
  public record Summary(
      UUID id,
      String name,
      String description,
      String language,
      String version,
      String ownerId,
      ComplianceStatus compliance,
      Instant updatedAt) {

    static Summary of(Snippet snippet) {
      return new Summary(
          snippet.getId(),
          snippet.getName(),
          snippet.getDescription(),
          snippet.getLanguage(),
          snippet.getVersion(),
          snippet.getOwnerId(),
          snippet.getCompliance(),
          snippet.getUpdatedAt());
    }
  }

  /** Single snippet view, with its content and the lint rules it breaks. */
  public record Detail(
      UUID id,
      String name,
      String description,
      String language,
      String version,
      String ownerId,
      ComplianceStatus compliance,
      List<LintViolation> lintViolations,
      String content,
      Instant createdAt,
      Instant updatedAt) {

    static Detail of(SnippetDetails details) {
      Snippet snippet = details.snippet();
      return new Detail(
          snippet.getId(),
          snippet.getName(),
          snippet.getDescription(),
          snippet.getLanguage(),
          snippet.getVersion(),
          snippet.getOwnerId(),
          snippet.getCompliance(),
          snippet.getLintViolations(),
          details.content(),
          snippet.getCreatedAt(),
          snippet.getUpdatedAt());
    }
  }
}
