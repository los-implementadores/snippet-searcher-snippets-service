package org.snippetsearcher.snippets.snippet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.snippetsearcher.snippets.language.RuleViolation;

/**
 * What this service publishes to its outbound stream and what it understands from its inbound
 * stream, in its own vocabulary. It doesn't know who consumes or produces them: the event mediator
 * translates between services. The full contract, with examples, is in the README.
 */
public final class SnippetMessages {

  /** A snippet was created, or its content, language or version changed. */
  public static final String SNIPPET_SAVED = "snippet-saved";

  public static final String SNIPPET_DELETED = "snippet-deleted";

  /** The snippet has to be linted again (the owner's rules or the parser changed). */
  public static final String SNIPPET_NEEDS_LINT = "snippet-needs-lint";

  /** The snippet has to be formatted again (the owner's format rules changed). */
  public static final String SNIPPET_NEEDS_FORMAT = "snippet-needs-format";

  public static final String LINT_RESULT = "lint-result";
  public static final String FORMAT_RESULT = "format-result";
  public static final String SHARE_ADDED = "share-added";
  public static final String RELINT_OWNER = "relint-owner";
  public static final String REFORMAT_OWNER = "reformat-owner";
  public static final String REVALIDATE_LANGUAGE = "revalidate-language";

  private SnippetMessages() {}

  /**
   * Published as {@link #SNIPPET_SAVED}. Lint and format results must echo the revision they
   * answer: results for an older revision are discarded.
   */
  public record SnippetSaved(
      UUID snippetId,
      String ownerId,
      String language,
      String version,
      String content,
      long lintRevision,
      long formatRevision) {

    static SnippetSaved of(Snippet snippet, String content) {
      return new SnippetSaved(
          snippet.getId(),
          snippet.getOwnerId(),
          snippet.getLanguage(),
          snippet.getVersion(),
          content,
          snippet.getLintRevision(),
          snippet.getFormatRevision());
    }
  }

  /** Published as {@link #SNIPPET_DELETED}. */
  public record SnippetDeleted(UUID snippetId, String ownerId) {}

  /** Published as {@link #SNIPPET_NEEDS_LINT} or {@link #SNIPPET_NEEDS_FORMAT}. */
  public record AnalysisRequest(
      UUID snippetId,
      String ownerId,
      String language,
      String version,
      String content,
      long revision) {}

  /** Consumed as {@link #LINT_RESULT}. An empty list of violations means compliant. */
  public record LintResult(
      @NotNull UUID snippetId,
      @NotNull Long revision,
      @NotNull List<@Valid @NotNull RuleViolation> violations) {}

  /** Consumed as {@link #FORMAT_RESULT}. */
  public record FormatResult(
      @NotNull UUID snippetId, @NotNull Long revision, @NotNull String content) {}

  /** Consumed as {@link #SHARE_ADDED}: the user can now read the snippet and its tests. */
  public record ShareAdded(@NotNull UUID snippetId, @NotBlank String userId) {}

  /** Consumed as {@link #RELINT_OWNER} or {@link #REFORMAT_OWNER}. */
  public record OwnerRulesChanged(@NotBlank String ownerId, @NotBlank String language) {}

  /** Consumed as {@link #REVALIDATE_LANGUAGE}: a new parser version was released. */
  public record LanguageReleased(@NotBlank String language, String version) {}
}
