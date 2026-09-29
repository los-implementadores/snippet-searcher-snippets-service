package org.snippetsearcher.snippets.storage;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.stereotype.Component;

/** Stores snippet source code in the bucket, one object per snippet keyed by its id. */
@Component
public class SnippetContentStore {

  private final ObjectStorage storage;
  private final String container;

  public SnippetContentStore(ObjectStorage storage, StorageProperties properties) {
    this.storage = storage;
    this.container = properties.container();
  }

  public void save(UUID snippetId, String content) {
    storage.put(container, snippetId.toString(), content.getBytes(StandardCharsets.UTF_8));
  }

  public String load(UUID snippetId) {
    return storage
        .get(container, snippetId.toString())
        .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
        .orElseThrow(
            () ->
                new DownstreamServiceException(
                    "Content of snippet " + snippetId + " is missing from the bucket", null));
  }

  public void delete(UUID snippetId) {
    storage.delete(container, snippetId.toString());
  }
}
