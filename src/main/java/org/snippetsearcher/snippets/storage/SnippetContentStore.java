package org.snippetsearcher.snippets.storage;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Stores snippet source code in the bucket and owns its keys. Each content revision of the original
 * gets its own key, {@code <id>.<revision>}; content saved before revisions existed lives under the
 * bare id (revision 0). Each format request gets its own key, {@code <id>.formatted.<revision>},
 * where the language service writes the result: a late result for an older revision lands in its
 * own key and never overwrites a newer one. The snippet remembers which revisions are current.
 *
 * <p>The bucket is not part of the database transaction, so nothing the database still points to is
 * overwritten or deleted before the commit: new content goes to a new key, and the keys it replaces
 * are deleted after the commit. If the commit fails, the database keeps pointing to blobs that
 * still exist; at worst a blob is left orphaned.
 */
@Component
public class SnippetContentStore {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetContentStore.class);
  private static final String FORMATTED_SUFFIX = ".formatted";

  private final ObjectStorage storage;
  private final String container;

  public SnippetContentStore(ObjectStorage storage, StorageProperties properties) {
    this.storage = storage;
    this.container = properties.container();
  }

  /** Where that content revision of the snippet lives. */
  public BlobKey contentKey(UUID snippetId, long revision) {
    return new BlobKey(container, contentName(snippetId, revision));
  }

  /** Where the language service writes the formatted version of that format revision. */
  public BlobKey formattedKey(UUID snippetId, long revision) {
    return new BlobKey(container, snippetId + FORMATTED_SUFFIX + "." + revision);
  }

  /**
   * Stores a new content revision. If the transaction rolls back, the blob is deleted: nothing
   * points to it.
   */
  public void save(UUID snippetId, long revision, String content) {
    String key = contentName(snippetId, revision);
    put(key, content);
    afterCompletion(null, () -> storage.delete(container, key));
  }

  /**
   * Stores a new content revision that replaces {@code previousRevision}. The previous one is
   * deleted only once the transaction commits.
   */
  public void replace(UUID snippetId, long previousRevision, long revision, String content) {
    save(snippetId, revision, content);
    deleteAfterCommit(contentName(snippetId, previousRevision));
  }

  /** The content of that revision, or empty if it is missing from the bucket. */
  public Optional<String> find(UUID snippetId, long revision) {
    return get(contentName(snippetId, revision));
  }

  public String load(UUID snippetId, long revision) {
    return find(snippetId, revision).orElseThrow(() -> missing("Content", snippetId));
  }

  /**
   * Stores a formatted version that arrived inline, for language services that still send the
   * content in {@code format-finished}.
   */
  public void saveFormatted(BlobKey key, String content) {
    put(key.key(), content);
  }

  public String loadFormatted(UUID snippetId, String key) {
    return get(key).orElseThrow(() -> missing("Formatted content", snippetId));
  }

  /** Deletes a formatted version nobody points to, right away. */
  public void deleteFormatted(String key) {
    storage.delete(container, key);
  }

  /** Deletes a formatted version the database points to until the transaction commits. */
  public void deleteFormattedAfterCommit(String key) {
    deleteAfterCommit(key);
  }

  /**
   * Once the transaction commits, deletes the original and the current formatted version, if any.
   * Formatted versions still being produced are deleted when their result arrives.
   */
  public void delete(UUID snippetId, long contentRevision, String currentFormattedKey) {
    deleteAfterCommit(contentName(snippetId, contentRevision));
    if (currentFormattedKey != null) {
      deleteAfterCommit(currentFormattedKey);
    }
  }

  private void deleteAfterCommit(String key) {
    afterCompletion(() -> storage.delete(container, key), null);
  }

  /**
   * Runs {@code onCommit} or {@code onRollback}, either of which may be null, when the current
   * transaction ends, or {@code onCommit} right away if there is none. A failure only leaves an
   * orphaned blob, so it is logged and not thrown: the transaction already ended.
   */
  private static void afterCompletion(Runnable onCommit, Runnable onRollback) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      runIfAny(onCommit);
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            try {
              if (status == STATUS_COMMITTED) {
                runIfAny(onCommit);
              } else if (status == STATUS_ROLLED_BACK) {
                runIfAny(onRollback);
              }
            } catch (RuntimeException e) {
              LOGGER.warn("Could not clean up the bucket; a blob may be left orphaned", e);
            }
          }
        });
  }

  private static void runIfAny(Runnable action) {
    if (action != null) {
      action.run();
    }
  }

  private static String contentName(UUID snippetId, long revision) {
    return revision == 0 ? snippetId.toString() : snippetId + "." + revision;
  }

  private void put(String key, String content) {
    storage.put(container, key, content.getBytes(StandardCharsets.UTF_8));
  }

  private Optional<String> get(String key) {
    return storage.get(container, key).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
  }

  private static DownstreamServiceException missing(String what, UUID snippetId) {
    return new DownstreamServiceException(
        what + " of snippet " + snippetId + " is missing from the bucket", null);
  }
}
