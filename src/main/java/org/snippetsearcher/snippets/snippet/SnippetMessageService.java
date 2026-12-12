package org.snippetsearcher.snippets.snippet;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.events.EventPublisher;
import org.snippetsearcher.snippets.events.UnprocessableMessageException;
import org.snippetsearcher.snippets.storage.BlobKey;
import org.snippetsearcher.snippets.storage.SnippetContentStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the messages that arrive on the inbound stream. Every operation is safe to repeat:
 * results for an older revision are discarded and sharing twice changes nothing.
 *
 * <p>If a snippet changes while a message is being applied (an edit, or another message), the
 * transaction fails with an optimistic locking error. That is a {@link RuntimeException}, so the
 * message stays pending and is retried against the current state.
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

  /**
   * A language service formatted a snippet. If the result answers the current format request, the
   * snippet points to it and the previous formatted version is deleted once that commits; otherwise
   * it is discarded and, if it was written to the bucket, deleted too. Results that still carry the
   * content inline are stored under the key of their revision.
   *
   * @throws UnprocessableMessageException if the result has neither key nor content, or its key is
   *     not the one this service handed out for that revision
   */
  public void applyFormat(SnippetMessages.FormatResult result) {
    BlobKey key = requireOwnKey(result);
    boolean written = result.formattedKey() != null;
    Optional<Snippet> found = snippets.findById(result.snippetId());
    if (found.isEmpty()) {
      LOGGER.info("Discarding format of deleted snippet {}", result.snippetId());
      discard(written, key);
      return;
    }
    Snippet snippet = found.get();
    String previous = snippet.getFormattedKey();
    if (!snippet.applyFormat(result.revision(), key.key())) {
      LOGGER.info(
          "Discarding format of snippet {} for revision {}: it is outdated",
          snippet.getId(),
          result.revision());
      discard(written && !key.key().equals(previous), key);
      return;
    }
    // Flushed before touching the bucket: if the snippet changed since it was loaded, this fails
    // here and the message is retried (and then discarded as outdated) without deleting the
    // formatted version the snippet still points to.
    snippets.flush();
    if (!written) {
      contents.saveFormatted(key, result.content());
    }
    if (previous != null && !previous.equals(key.key())) {
      contents.deleteFormattedAfterCommit(previous);
    }
  }

  /** The key this service handed out for the revision the result answers. */
  private BlobKey requireOwnKey(SnippetMessages.FormatResult result) {
    if (result.formattedKey() == null && result.content() == null) {
      throw new UnprocessableMessageException(
          "Format of snippet " + result.snippetId() + " has neither formattedKey nor content");
    }
    BlobKey key = contents.formattedKey(result.snippetId(), result.revision());
    if (result.formattedKey() != null && !result.formattedKey().equals(key)) {
      throw new UnprocessableMessageException(
          "Format of snippet "
              + result.snippetId()
              + " for revision "
              + result.revision()
              + " was written to "
              + result.formattedKey()
              + ", expected "
              + key);
    }
    return key;
  }

  private void discard(boolean written, BlobKey key) {
    if (written) {
      contents.deleteFormatted(key.key());
    }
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

  /**
   * A new version of the language library was released. Its version covers every module, so it may
   * have changed the linter or the formatter: every snippet of the language is linted and formatted
   * again.
   */
  public void revalidateLanguage(SnippetMessages.LanguageReleased release) {
    snippets
        .findByLanguage(normalize(release.language()))
        .forEach(
            snippet ->
                contentOf(snippet)
                    .ifPresent(
                        content -> {
                          publishLint(snippet, content);
                          publishFormat(snippet, content);
                        }));
  }

  private void requestLint(Snippet snippet) {
    contentOf(snippet).ifPresent(content -> publishLint(snippet, content));
  }

  private void requestFormat(Snippet snippet) {
    contentOf(snippet).ifPresent(content -> publishFormat(snippet, content));
  }

  private void publishLint(Snippet snippet, String content) {
    events.publish(
        SnippetMessages.SNIPPET_NEEDS_LINT,
        analysisRequest(snippet, content, null, snippet.requestLint()));
  }

  private void publishFormat(Snippet snippet, String content) {
    long revision = snippet.requestFormat();
    events.publish(
        SnippetMessages.SNIPPET_NEEDS_FORMAT,
        analysisRequest(
            snippet, content, contents.formattedKey(snippet.getId(), revision), revision));
  }

  /**
   * A snippet whose content is missing is skipped, so one broken snippet doesn't stop the rest. If
   * the bucket is down the exception propagates and the whole message is retried later.
   */
  private Optional<String> contentOf(Snippet snippet) {
    Optional<String> content = contents.find(snippet.getId(), snippet.getContentRevision());
    if (content.isEmpty()) {
      LOGGER.warn("Skipping snippet {}: its content is missing from the bucket", snippet.getId());
    }
    return content;
  }

  private SnippetMessages.AnalysisRequest analysisRequest(
      Snippet snippet, String content, BlobKey formattedKey, long revision) {
    return new SnippetMessages.AnalysisRequest(
        snippet.getId(),
        snippet.getOwnerId(),
        snippet.getLanguage(),
        snippet.getVersion(),
        content,
        contents.contentKey(snippet.getId(), snippet.getContentRevision()),
        formattedKey,
        revision);
  }

  private static String normalize(String language) {
    return language.trim().toLowerCase(Locale.ROOT);
  }
}
