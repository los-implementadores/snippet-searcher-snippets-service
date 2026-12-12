package org.snippetsearcher.snippets.storage;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.stereotype.Component;

/**
 * Stores snippet source code in the bucket and owns its keys. The original lives under the snippet
 * id, without a version. Each format request gets its own key, {@code <id>.formatted.<revision>},
 * where the language service writes the result: a late result for an older revision lands in its
 * own key and never overwrites a newer one. The snippet remembers which formatted key is current.
 */
@Component
public class SnippetContentStore {

  private static final String FORMATTED_SUFFIX = ".formatted";

  private final ObjectStorage storage;
  private final String container;

  public SnippetContentStore(ObjectStorage storage, StorageProperties properties) {
    this.storage = storage;
    this.container = properties.container();
  }

  /** Where the original content of the snippet lives. */
  public BlobKey contentKey(UUID snippetId) {
    return new BlobKey(container, snippetId.toString());
  }

  /** Where the language service writes the formatted version of that format revision. */
  public BlobKey formattedKey(UUID snippetId, long revision) {
    return new BlobKey(container, snippetId + FORMATTED_SUFFIX + "." + revision);
  }

  public void save(UUID snippetId, String content) {
    put(snippetId.toString(), content);
  }

  /** The original content, or empty if it is missing from the bucket. */
  public Optional<String> find(UUID snippetId) {
    return get(snippetId.toString());
  }

  public String load(UUID snippetId) {
    return find(snippetId).orElseThrow(() -> missing("Content", snippetId));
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

  public void deleteFormatted(String key) {
    storage.delete(container, key);
  }

  /**
   * Deletes the original and the current formatted version, if any. Formatted versions still being
   * produced are deleted when their result arrives.
   */
  public void delete(UUID snippetId, String currentFormattedKey) {
    storage.delete(container, snippetId.toString());
    if (currentFormattedKey != null) {
      storage.delete(container, currentFormattedKey);
    }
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
