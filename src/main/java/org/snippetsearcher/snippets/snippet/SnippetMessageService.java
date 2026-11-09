package org.snippetsearcher.snippets.snippet;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.events.EventPublisher;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the messages that arrive on the inbound stream. Every operation is safe to repeat:
 * results for an older revision are discarded and sharing twice changes nothing.
 */
@Service
@Transactional
public class SnippetMessageService {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetMessageService.class);

  private final SnippetRepository snippets;
  private final SnippetContentStore contents;
  private final EventPublisher events;

  public SnippetMessageService(
      SnippetRepository snippets, SnippetContentStore contents, EventPublisher events) {
    this.snippets = snippets;
    this.contents = contents;
    this.events = events;
  }

  public void applyLint(SnippetMessages.LintResult result) {
    snippets
        .findById(result.snippetId())
        .ifPresentOrElse(
            snippet -> {
              List<LintViolation> violations =
                  result.violations().stream().map(LintViolation::from).toList();
              if (!snippet.applyLint(result.revision(), violations)) {
                LOGGER.info(
                    "Ignoring lint of snippet {} for revision {}: it is outdated",
                    snippet.getId(),
                    result.revision());
              }
            },
            () -> LOGGER.info("Ignoring lint of deleted snippet {}", result.snippetId()));
  }

  public void applyFormat(SnippetMessages.FormatResult result) {
    snippets
        .findById(result.snippetId())
        .ifPresentOrElse(
            snippet -> {
              if (snippet.applyFormat(result.revision())) {
                contents.saveFormatted(snippet.getId(), result.content());
              } else {
                LOGGER.info(
                    "Ignoring format of snippet {} for revision {}: it is outdated",
                    snippet.getId(),
                    result.revision());
              }
            },
            () -> LOGGER.info("Ignoring format of deleted snippet {}", result.snippetId()));
  }

  public void addShare(SnippetMessages.ShareAdded share) {
    snippets
        .findById(share.snippetId())
        .ifPresentOrElse(
            snippet -> snippet.shareWith(share.userId()),
            () -> LOGGER.info("Ignoring share of deleted snippet {}", share.snippetId()));
  }

  /**
   * The owner changed their lint rules: every snippet of theirs in that language is linted again.
   */
  public void relintOwner(SnippetMessages.OwnerRulesChanged change) {
    snippets
        .findByOwnerIdAndLanguage(change.ownerId(), normalize(change.language()))
        .forEach(this::requestLint);
  }

  /**
   * The owner changed their format rules: every snippet of theirs in that language is reformatted.
   */
  public void reformatOwner(SnippetMessages.OwnerRulesChanged change) {
    snippets
        .findByOwnerIdAndLanguage(change.ownerId(), normalize(change.language()))
        .forEach(this::requestFormat);
  }

  /** A new parser version was released: every snippet of the language is evaluated again. */
  public void revalidateLanguage(SnippetMessages.LanguageReleased release) {
    snippets.findByLanguage(normalize(release.language())).forEach(this::requestLint);
  }

  private void requestLint(Snippet snippet) {
    contentOf(snippet)
        .ifPresent(
            content ->
                events.publish(
                    SnippetMessages.SNIPPET_NEEDS_LINT,
                    analysisRequest(snippet, content, snippet.requestLint())));
  }

  private void requestFormat(Snippet snippet) {
    contentOf(snippet)
        .ifPresent(
            content ->
                events.publish(
                    SnippetMessages.SNIPPET_NEEDS_FORMAT,
                    analysisRequest(snippet, content, snippet.requestFormat())));
  }

  /**
   * A snippet whose content is missing is skipped, so one broken snippet doesn't stop the rest. If
   * the bucket is down the exception propagates and the whole message is retried later.
   */
  private Optional<String> contentOf(Snippet snippet) {
    Optional<String> content = contents.find(snippet.getId());
    if (content.isEmpty()) {
      LOGGER.warn("Skipping snippet {}: its content is missing from the bucket", snippet.getId());
    }
    return content;
  }

  private static SnippetMessages.AnalysisRequest analysisRequest(
      Snippet snippet, String content, long revision) {
    return new SnippetMessages.AnalysisRequest(
        snippet.getId(),
        snippet.getOwnerId(),
        snippet.getLanguage(),
        snippet.getVersion(),
        content,
        revision);
  }

  private static String normalize(String language) {
    return language.trim().toLowerCase(Locale.ROOT);
  }
}
