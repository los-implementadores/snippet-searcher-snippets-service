package org.snippetsearcher.snippets.snippet;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.snippetsearcher.snippets.language.RuleViolation;
import org.snippetsearcher.snippets.storage.BlobKey;

/**
 * What this service publishes to its outbound stream, in its own vocabulary, and what it
 * understands from the outbound streams of the services it reacts to, in their vocabulary (each
 * producer names what happened to it). The full contract, with examples, is in the README.
 */
public final class SnippetMessages {

  /** A snippet was created, or its content, language or version changed. */
  public static final String SNIPPET_SAVED = "snippet-saved";

  public static final String SNIPPET_DELETED = "snippet-deleted";

  /** The snippet has to be linted again (the owner's rules or the parser changed). */
  public static final String SNIPPET_NEEDS_LINT = "snippet-needs-lint";

  /** The snippet has to be formatted again (the owner's format rules changed). */
  public static final String SNIPPET_NEEDS_FORMAT = "snippet-needs-format";

  /** A language service linted a snippet. */
  public static final String LINT_FINISHED = "lint-finished";

  /** A language service formatted a snippet. */
  public static final String FORMAT_FINISHED = "format-finished";

  /** The permissions service gave a user read access to a snippet. */
  public static final String ACCESS_GRANTED = "access-granted";

  /** A user changed their lint rules for a language: their snippets have to be linted again. */
  public static final String LINT_RULES_CHANGED = "lint-rules-changed";

  /**
   * A user changed their format rules for a language: their snippets have to be formatted again.
   */
  public static final String FORMAT_RULES_CHANGED = "format-rules-changed";

  /**
   * A language service runs a new parser version: every snippet of the language is linted again.
   */
  public static final String PARSER_RELEASED = "parser-released";

  /**
   * Internal: one snippet of a bulk reprocessing (rule change or new parser) has to be linted
   * and/or formatted again. Each one is a message of its own, so a failing snippet is retried and
   * dead-lettered alone, without holding back the rest.
   */
  public static final String SNIPPET_REANALYSIS_REQUESTED = "snippet-reanalysis-requested";

  private SnippetMessages() {}

  /**
   * Published as {@link #SNIPPET_SAVED}. Lint and format results must echo the revision they
   * answer: results for an older revision are discarded.
   *
   * <p>The code goes by reference: {@code contentKey} is where the original is, and {@code
   * formattedKey} where the language service writes the formatted version of {@code
   * formatRevision}. {@code content} is still sent while language services move to the keys.
   */
  public record SnippetSaved(
      UUID snippetId,
      String ownerId,
      String language,
      String version,
      String content,
      BlobKey contentKey,
      BlobKey formattedKey,
      long lintRevision,
      long formatRevision) {}

  /** Published as {@link #SNIPPET_DELETED}. */
  public record SnippetDeleted(UUID snippetId, String ownerId) {}

  /**
   * Published as {@link #SNIPPET_NEEDS_LINT} or {@link #SNIPPET_NEEDS_FORMAT}. {@code formattedKey}
   * is only sent with {@link #SNIPPET_NEEDS_FORMAT}: where to write the formatted version of that
   * revision. {@code content} is still sent while language services move to the keys.
   */
  public record AnalysisRequest(
      UUID snippetId,
      String ownerId,
      String language,
      String version,
      String content,
      BlobKey contentKey,
      @JsonInclude(JsonInclude.Include.NON_NULL) BlobKey formattedKey,
      long revision) {}

  /** Consumed as {@link #LINT_FINISHED}. An empty list of violations means compliant. */
  public record LintResult(
      @NotNull UUID snippetId,
      @NotNull Long revision,
      @NotNull List<@Valid @NotNull RuleViolation> violations) {}

  /**
   * Consumed as {@link #FORMAT_FINISHED}. The language service wrote the formatted version in
   * {@code formattedKey}, the key it received for that revision. Language services that haven't
   * moved to the keys yet send {@code content} instead.
   */
  public record FormatResult(
      @NotNull UUID snippetId,
      @NotNull Long revision,
      @Valid BlobKey formattedKey,
      String content) {}

  /** Consumed as {@link #ACCESS_GRANTED}: the user can now read the snippet and its tests. */
  public record ShareAdded(@NotNull UUID snippetId, @NotBlank String userId) {}

  /** Consumed as {@link #LINT_RULES_CHANGED} or {@link #FORMAT_RULES_CHANGED}. */
  public record OwnerRulesChanged(@NotBlank String ownerId, @NotBlank String language) {}

  /** Consumed as {@link #PARSER_RELEASED}: a new parser version was released. */
  public record LanguageReleased(@NotBlank String language, String version) {}

  /**
   * Published to and consumed from the internal stream as {@link #SNIPPET_REANALYSIS_REQUESTED}.
   */
  public record ReanalysisRequest(
      @NotNull UUID snippetId, boolean lint, boolean format, Boolean tests) {
    public ReanalysisRequest {
      tests = Boolean.TRUE.equals(tests);
    }

    public ReanalysisRequest(UUID snippetId, boolean lint, boolean format) {
      this(snippetId, lint, format, false);
    }
  }
}
