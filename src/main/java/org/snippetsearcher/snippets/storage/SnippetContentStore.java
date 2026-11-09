package org.snippetsearcher.snippets.storage;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.stereotype.Component;

/**
 * Stores snippet source code in the bucket: the original under the snippet id and the formatted
 * version, once the language service produced it, under {@code <id>.formatted}.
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

  public void saveFormatted(UUID snippetId, String content) {
    put(formattedKey(snippetId), content);
  }

  public String loadFormatted(UUID snippetId) {
    return get(formattedKey(snippetId)).orElseThrow(() -> missing("Formatted content", snippetId));
  }

  public void delete(UUID snippetId) {
    storage.delete(container, snippetId.toString());
    storage.delete(container, formattedKey(snippetId));
  }

  private void put(String key, String content) {
    storage.put(container, key, content.getBytes(StandardCharsets.UTF_8));
  }

  private Optional<String> get(String key) {
    return storage.get(container, key).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
  }

  private static String formattedKey(UUID snippetId) {
    return snippetId + FORMATTED_SUFFIX;
  }

  private static DownstreamServiceException missing(String what, UUID snippetId) {
    return new DownstreamServiceException(
        what + " of snippet " + snippetId + " is missing from the bucket", null);
  }
}
